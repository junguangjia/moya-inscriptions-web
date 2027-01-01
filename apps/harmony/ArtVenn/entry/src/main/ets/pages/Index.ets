import { common, ConfigurationConstant, Want } from '@kit.AbilityKit';
import { LengthMetrics, SymbolGlyphModifier, window } from '@kit.ArkUI';
import {
  BlurStrategy,
  HdsListItemCard,
  HdsNavDestination,
  HdsNavigation,
  HdsNavigationTitleMode,
  HdsTabs,
  HdsTabsController,
  PrefixIcon,
  SuffixArrow,
  SuffixSwitch,
  SuffixTextAndArrow,
  hdsMaterial
} from '@kit.UIDesignKit';
import {
  ART_VENN_ADAPTIVE,
  ART_VENN_WINDOW_INSETS,
  AdaptiveHeightBreakpoint,
  AdaptiveWidthBreakpoint,
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HDS_CARD_RADIUS_VP,
  HarmonyPalette,
  HdsCircularIconButton,
  HdsSectionHeader,
  HdsSegmentControl,
  HdsSegmentOption,
  HdsStretchingTabStrip,
  buildHdsTitleBarStyle,
  mapSystemHeightBreakpointEnum,
  resolveHarmonyPalette,
  resolveSmoothSpringCurve,
  resolveSnappySpringCurve
} from '@artvenn/design-system';
import {
  AuthorProfile,
  DiscoverInterestOption,
  DiscoverItem,
  DiscussionTargetType,
  InterestDimension,
  PrivacyVisibility,
  ThreadSummary,
  isSafeExternalLinkUrl
} from '@artvenn/core-model';
import { FeedLayoutPreference, ThemePreference } from '@artvenn/core-storage';
import {
  QaScenarioOption,
  getQaScenarioOptions
} from '@artvenn/feature-qa';
import { DiscoverScreen } from '@artvenn/feature-discover';
import { CatalogScreen } from '@artvenn/feature-catalog';
import { WorkPageScreen } from '@artvenn/feature-workpage';
import { AccountSecurityScreen, AuthFlowSheet } from '@artvenn/feature-auth';
import {
  AvatarEditorSheet,
  CoverEditorSheet,
  ProfileScreen,
  buildXuanSampleBitmap
} from '@artvenn/feature-profile';
import { ThreadsScreen } from '@artvenn/feature-threads';
import {
  FeedbackSheet,
  MessagesHubScreen
} from '@artvenn/feature-messages';
import {
  AccountDeletionSheet,
  AppealSignInSheet,
  ModerationCenterScreen,
  ReportSheet
} from '@artvenn/feature-moderation';
import { ComposerScreen } from '@artvenn/feature-publish';
import { TimelineScreen } from '@artvenn/feature-timeline';
import {
  ArticleReaderScreen,
  CollectionDetailScreen,
  CollectionsListView,
  NewsArticlesListView
} from '@artvenn/feature-news';
import {
  AgentOAuthSheet,
  ArticleEditorScreen
} from '@artvenn/feature-article-editor';
import {
  pickMultiplePhotosForComposer,
  pickSinglePhotoAsRgba
} from '../runtime/PhotoPickerBridge';
import {
  mapSystemWidthBreakpoint,
  sanitizeDimensionVp
} from '../adaptive/LayoutMetrics';
import {
  AppShellState,
  DiscussionSubTab,
  PrimaryTabId,
  connectAppShellState
} from '../state/AppShellState';
import { ShellHistoryEntry } from '../state/NavigationHistoryStack';

interface TabNavSpec {
  readonly id: PrimaryTabId;
  readonly label: string;
  readonly symbol: Resource;
  readonly activeSymbol: Resource;
}

const PRIMARY_TABS: ReadonlyArray<TabNavSpec> = [
  {
    id: 'discover',
    label: '发现',
    symbol: $r('sys.symbol.discover'),
    activeSymbol: $r('sys.symbol.discover_fill')
  },
  {
    id: 'news',
    label: '近闻',
    symbol: $r('sys.symbol.book_pages'),
    activeSymbol: $r('sys.symbol.book_pages_fill')
  },
  {
    id: 'catalog',
    label: '碑帖',
    symbol: $r('sys.symbol.square_grid_2x2'),
    activeSymbol: $r('sys.symbol.square_fill_grid_2x2')
  },
  {
    id: 'timeline',
    label: '时间轴',
    symbol: $r('sys.symbol.clock'),
    activeSymbol: $r('sys.symbol.clock_fill')
  },
  {
    id: 'me',
    label: '我',
    symbol: $r('sys.symbol.person'),
    activeSymbol: $r('sys.symbol.person_fill')
  }
];

const DISCUSSION_STRETCHING_TABS: ReadonlyArray<HdsSegmentOption> = [
  { id: 'news', label: '资讯', symbol: $r('sys.symbol.doc_plaintext') },
  { id: 'threads', label: '话题', symbol: $r('sys.symbol.ellipsis_message') },
  { id: 'articles', label: '专题', symbol: $r('sys.symbol.book') }
];

const THEME_SEGMENTS: ReadonlyArray<HdsSegmentOption> = [
  { id: 'light', label: '浅色', symbol: $r('sys.symbol.sun_max') },
  { id: 'dark', label: '深色', symbol: $r('sys.symbol.moon') },
  { id: 'system', label: '跟随系统' }
];

const LAYOUT_SEGMENTS: ReadonlyArray<HdsSegmentOption> = [
  { id: 'calligraphy', label: '书法横卷', symbol: $r('sys.symbol.rectangle_split_3x1') },
  { id: 'normal', label: '双列览图', symbol: $r('sys.symbol.square_grid_2x2') }
];

@Entry
@ComponentV2
struct Index {
  @Local private shell: AppShellState = connectAppShellState();
  @Local private containerWidthVp: number = 0;
  @Local private containerHeightVp: number = 0;
  @Local private modalSheetPresented: boolean = false;
  @Local private tabBounceCounters: number[] = [0, 0, 0, 0, 0];
  @Local private discussionSwipeProgress: number = 0;
  @Local private discussionSwiping: boolean = false;
  @Local private ownProfileCoverDark: boolean = false;
  @Local private visitorProfileCoverDark: boolean = false;

  private readonly navPathStack: NavPathStack = new NavPathStack();
  private readonly hdsTabsController: HdsTabsController = new HdsTabsController();
  private readonly discussionSwiperController: SwiperController = new SwiperController();
  private readonly meNavStack: NavPathStack = new NavPathStack();
  private readonly meGuestScroller: Scroller = new Scroller();
  private suppressNextStackSync: boolean = false;
  private lastAppliedColorMode: number = -1;
  private lastAppliedBarContentColor: string = '';

  @Computed
  get useVerticalTabRail(): boolean {
    return ART_VENN_ADAPTIVE.useVerticalTabRail;
  }

  @Computed
  get activeRailWidthVp(): number {
    return ART_VENN_ADAPTIVE.railWidthVp;
  }

  @Computed
  get effectiveRailWidthVp(): number {
    return this.useVerticalTabRail ? (this.activeRailWidthVp + ART_VENN_WINDOW_INSETS.leftVp) : 0;
  }

  @Computed
  get contentPaneWidthVp(): number {
    const railOrLeftCutout = this.useVerticalTabRail ? this.effectiveRailWidthVp : ART_VENN_WINDOW_INSETS.leftVp;
    return Math.max(
      280,
      Math.round((ART_VENN_ADAPTIVE.windowWidthVp - railOrLeftCutout - ART_VENN_WINDOW_INSETS.rightVp) * 10) / 10
    );
  }

  @Computed
  get floatingCapsuleSideMarginVp(): number {
    return ART_VENN_WINDOW_INSETS.resolveFloatingCapsuleSideMarginVp(14);
  }

  @Computed
  get floatingCapsuleWidthVp(): number {
    return ART_VENN_WINDOW_INSETS.resolveFloatingCapsuleWidthVp(ART_VENN_ADAPTIVE.windowWidthVp, 14);
  }

  @Computed
  get hasPushedDestination(): boolean {
    return this.shell.navHistory.revision >= 0 && this.shell.navHistory.snapshot().length > 0;
  }

  @Computed
  get isNarrowCompactShell(): boolean {
    return this.contentPaneWidthVp < 380;
  }

  @Computed
  get discussionTabItemWidthVp(): number {
    if (this.isNarrowCompactShell) {
      return 52;
    }
    return this.useVerticalTabRail ? 64 : 58;
  }

  @Computed
  get activeTabIndex(): number {
    for (let i = 0; i < PRIMARY_TABS.length; i++) {
      if (PRIMARY_TABS[i].id === this.shell.activeTab) {
        return i;
      }
    }
    return 0;
  }

  @Computed
  get isDark(): boolean {
    return this.shell.isEffectiveDark();
  }

  @Computed
  get isDebugQaShowcase(): boolean {
    return this.shell.isQaAvailable() && this.shell.qaScenario !== 'live_backend';
  }

  @Computed
  get canOfferOneTapQaShowcase(): boolean {
    return this.shell.isQaAvailable() && this.shell.qaScenario === 'live_backend';
  }

  private enableFullQaShowcase(): void {
    ArtVennHaptics.trigger('selection_tick');
    this.shell.applyQaScenario('visual');
  }

  private addQaSamplePhotoToComposer(): void {
    if (!this.isDebugQaShowcase) {
      return;
    }
    const idx = this.shell.composerStore.photos.length + 1;
    const sample = buildXuanSampleBitmap(640, 800);
    this.shell.composerStore.addStaticPhoto(
      {
        width: sample.width,
        height: sample.height,
        rgba: sample.rgba,
        sourceUri: `memory://qa-sample-${idx}`
      },
      undefined,
      'image/png'
    );
  }

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Computed
  get isPhotoStudioDarkStage(): boolean {
    return this.shell.composerStore.photoEditOpen;
  }

  @Monitor('isDark', 'shell.themePreference', 'shell.activeTab', 'shell.navHistory.revision', 'shell.activeAccount', 'ownProfileCoverDark', 'visitorProfileCoverDark', 'isPhotoStudioDarkStage')
  onThemeModeChanged(): void {
    this.syncSystemBarAppearance();
  }

  @Monitor('activeModalSheetKind')
  onActiveModalSheetKindChanged(): void {
    this.modalSheetPresented = this.activeModalSheetKind.length > 0;
  }

  @Monitor('shell.navHistory.revision')
  onNavHistoryRevisionChanged(): void {
    if (this.suppressNextStackSync) {
      this.suppressNextStackSync = false;
      return;
    }
    this.reconcileNavPathStack();
  }

  aboutToAppear(): void {
    this.modalSheetPresented = this.activeModalSheetKind.length > 0;
    this.reconcileNavPathStack();
  }

  private reconcileNavPathStack(): void {
    const target: ReadonlyArray<ShellHistoryEntry> = this.shell.navHistory.snapshot();
    const animated = !this.shell.reduceMotion;
    const currentSize = this.navPathStack.size();
    if (target.length === 0) {
      if (currentSize > 0) {
        this.navPathStack.clear(animated);
      }
      return;
    }
    const allNames: string[] = this.navPathStack.getAllPathName();
    let commonLen = 0;
    const limit = Math.min(allNames.length, target.length);
    while (commonLen < limit) {
      const existingParam: Object | undefined = this.navPathStack.getParamByIndex(commonLen) as Object | undefined;
      const existingTargetId: string = typeof existingParam === 'string' ? existingParam : '';
      if (allNames[commonLen] !== target[commonLen].kind || existingTargetId !== target[commonLen].targetId) {
        break;
      }
      commonLen++;
    }
    const popsNeeded = allNames.length - commonLen;
    for (let i = 0; i < popsNeeded; i++) {
      this.navPathStack.pop(animated && i === popsNeeded - 1);
    }
    for (let i = commonLen; i < target.length; i++) {
      this.navPathStack.pushPathByName(target[i].kind, target[i].targetId, animated && i === target.length - 1);
    }
  }

  private handleNativeDestinationBack(kind: string): boolean {
    if (kind === 'article_editor') {
      if (this.shell.articleAuthoringStore.imageEditBlockId.length > 0) {
        this.shell.articleAuthoringStore.imageEditBlockId = '';
        return true;
      }
      if (this.shell.articleAuthoringStore.publishSheetOpen) {
        this.shell.articleAuthoringStore.publishSheetOpen = false;
        return true;
      }
      if (this.shell.articleAuthoringStore.draftsDrawerOpen) {
        this.shell.articleAuthoringStore.draftsDrawerOpen = false;
        return true;
      }
      if (this.shell.articleAuthoringStore.dirty) {
        this.shell.articleAuthoringStore.persistLocalEncryptedDraft();
      }
    } else if (kind === 'composer') {
      if (this.shell.composerStore.photoEditOpen) {
        this.shell.composerStore.photoEditOpen = false;
        return true;
      }
      if (this.shell.composerStore.sealConfirmOpen) {
        this.shell.composerStore.sealConfirmOpen = false;
        return true;
      }
      this.shell.composerStore.leaveComposerCleanly();
    } else if (kind === 'work_page') {
      if (this.shell.colophonStore.composerOpen) {
        this.shell.colophonStore.cancelComposer();
        return true;
      }
      if (this.shell.workPageStore.sheetMode !== 'none') {
        this.shell.workPageStore.closeSheet();
        return true;
      }
    } else if (kind === 'article_reader') {
      if (this.shell.colophonStore.composerOpen) {
        this.shell.colophonStore.cancelComposer();
        return true;
      }
      if (this.shell.newsStore.articleColophonOpen) {
        this.shell.newsStore.articleColophonOpen = false;
        return true;
      }
    }
    // Let HdsNavDestination execute the native HarmonyOS interactive pop transition while syncing AppShellState!
    const beforeRev = this.shell.navHistory.revision;
    this.suppressNextStackSync = true;
    const popped = this.shell.popTopSurface();
    if (this.shell.navHistory.revision === beforeRev) {
      this.suppressNextStackSync = false;
      // If `popTopSurface()` dismissed an out-of-sync overlay without changing navHistory, consume Back cleanly.
      return popped;
    }
    return false;
  }

  @Computed
  get isOverDarkOwnProfileCover(): boolean {
    // Read all @Trace/@Local dependencies unconditionally BEFORE short-circuiting so ArkUI V2 tracks every state change.
    const navRev = this.shell.navHistory.revision;
    const acct = this.shell.activeAccount;
    const tab = this.shell.activeTab;
    const darkCover = this.ownProfileCoverDark;
    const verticalRail = this.useVerticalTabRail;
    return !verticalRail &&
      navRev >= 0 &&
      this.shell.navHistory.snapshot().length === 0 &&
      tab === 'me' &&
      acct !== undefined &&
      this.shell.isSignedIn() &&
      darkCover;
  }

  private syncSystemBarAppearance(): void {
    try {
      const ctx = this.getUIContext().getHostContext() as common.UIAbilityContext;
      const appCtx = ctx.getApplicationContext();
      const targetColorMode = this.shell.themePreference === 'system'
        ? ConfigurationConstant.ColorMode.COLOR_MODE_NOT_SET
        : (this.isDark
          ? ConfigurationConstant.ColorMode.COLOR_MODE_DARK
          : ConfigurationConstant.ColorMode.COLOR_MODE_LIGHT);
      if (targetColorMode !== this.lastAppliedColorMode) {
        this.lastAppliedColorMode = targetColorMode;
        appCtx.setColorMode(targetColorMode);
      }
      const navSnap: ReadonlyArray<ShellHistoryEntry> = this.shell.navHistory.snapshot();
      const topDestKind: string = navSnap.length > 0 ? navSnap[navSnap.length - 1].kind : '';
      const overDarkProfileCover =
        (topDestKind === 'author_profile' && this.visitorProfileCoverDark) ||
        (topDestKind.length === 0 && this.shell.activeTab === 'me' && this.shell.isSignedIn() && this.ownProfileCoverDark);
      const overDarkPhotoStudio: boolean = this.isPhotoStudioDarkStage;
      const contentColor = (this.isDark || overDarkProfileCover || overDarkPhotoStudio) ? '#E7E1D6' : '#27241F';
      if (contentColor !== this.lastAppliedBarContentColor) {
        this.lastAppliedBarContentColor = contentColor;
        window.getLastWindow(ctx).then((win: window.Window) => {
          win.setWindowSystemBarProperties({
            statusBarColor: '#00000000',
            navigationBarColor: '#00000000',
            statusBarContentColor: contentColor,
            navigationBarContentColor: contentColor
          }).catch(() => {});
        }).catch(() => {});
      }
    } catch {
      // Safe no-op in headless unit-test hosts.
    }
  }

  onBackPress(): boolean {
    if (this.shell.agentOAuthSheetOpen) {
      if (this.shell.agentOAuthStore.ephemeralResumeUrl.length > 0) {
        this.shell.agentOAuthStore.closeEphemeralWeb();
        return true;
      }
      this.shell.agentOAuthSheetOpen = false;
      return true;
    }
    if (this.activeModalSheetKind.length > 0) {
      this.closeActiveModalSheet();
      return true;
    }
    if (this.shell.timelineStore.deckOpen) {
      this.shell.timelineStore.closeCardDeck();
      return true;
    }
    if (this.shell.timelineStore.yearSheetOpen) {
      this.shell.timelineStore.closeYearSheet();
      return true;
    }
    if (this.shell.activeTab === 'catalog' && this.shell.catalogStore.searchOpen) {
      this.shell.catalogStore.closeSearch();
      return true;
    }
    if (this.navPathStack.size() > 0) {
      const names = this.navPathStack.getAllPathName();
      const topKind = names.length > 0 ? names[names.length - 1] : '';
      if (this.handleNativeDestinationBack(topKind)) {
        return true;
      }
      this.navPathStack.pop(!this.shell.reduceMotion);
      return true;
    }
    if (this.shell.activeTab === 'news' && this.shell.discussionSubTab === 'threads') {
      if (this.shell.threadsStore.focusedAnswerWorkId.length > 0 || this.shell.threadsStore.focusedAnswerIndex >= 0) {
        this.shell.threadsStore.focusedAnswerWorkId = '';
        this.shell.threadsStore.focusedAnswerIndex = -1;
        return true;
      }
      if (this.shell.threadsStore.selectedThread !== undefined) {
        this.shell.threadsStore.closeThreadDetail();
        return true;
      }
    }
    return false;
  }

  private openExternalUrl(rawUrl: string): void {
    if (!isSafeExternalLinkUrl(rawUrl)) {
      this.shell.statusBanner = '链接格式不受支持，已阻止打开。';
      return;
    }
    try {
      const ctx = this.getUIContext().getHostContext() as common.UIAbilityContext;
      const want: Want = {
        action: 'ohos.want.action.viewData',
        entities: ['entity.system.browsable'],
        uri: rawUrl
      };
      ctx.startAbility(want).catch(() => {
        this.shell.statusBanner = `请在浏览器打开：${rawUrl}`;
      });
    } catch {
      this.shell.statusBanner = `请在浏览器打开：${rawUrl}`;
    }
  }

  private openExternalPolicy(relativePath: string): void {
    const url = this.shell.api.buildPolicyUrl(relativePath);
    this.openExternalUrl(url);
  }

  private resolveSafeMedia(rawSrc: string): string {
    return this.shell.api.resolveMediaUrl(rawSrc) ?? '';
  }

  private async pickPhotoForAvatar(): Promise<void> {
    const picked = await pickSinglePhotoAsRgba(1024);
    if (picked.cancelled) {
      return;
    }
    if (picked.ok && picked.bitmap !== undefined) {
      this.shell.avatarEditorStore.selectSourceBitmap(picked.bitmap);
    } else {
      this.shell.avatarEditorStore.reportPickerDecodeFailure(picked.uri, picked.errorMessage);
    }
  }

  private async pickPhotoForCover(): Promise<void> {
    const picked = await pickSinglePhotoAsRgba(1600);
    if (picked.cancelled) {
      return;
    }
    if (picked.ok && picked.bitmap !== undefined) {
      this.shell.coverEditorStore.selectSourceBitmap(picked.bitmap);
    } else {
      this.shell.coverEditorStore.reportPickerDecodeFailure(picked.uri, picked.errorMessage);
    }
  }

  private async pickPhotosForComposer(): Promise<void> {
    const remaining = Math.max(1, this.shell.composerStore.effectiveMaxItems() - this.shell.composerStore.photos.length);
    const res = await pickMultiplePhotosForComposer(remaining);
    if (res.cancelled) {
      return;
    }
    if (res.errorMessage.length > 0 && res.items.length === 0) {
      this.shell.composerStore.errorMessage = res.errorMessage;
      return;
    }
    for (let i = 0; i < res.items.length; i++) {
      const it = res.items[i];
      this.shell.composerStore.addStaticPhoto(it.frame, it.rawBytes, it.mime);
    }
  }

  private async pickLocalPhotoForArticle(forCover: boolean): Promise<void> {
    const res = await pickMultiplePhotosForComposer(forCover ? 1 : 4);
    if (res.cancelled) {
      return;
    }
    if (res.errorMessage.length > 0 && res.items.length === 0) {
      this.shell.articleAuthoringStore.errorMessage = res.errorMessage;
      return;
    }
    for (let i = 0; i < res.items.length; i++) {
      const it = res.items[i];
      await this.shell.uploadLocalPhotoForArticle(it.frame, it.rawBytes, it.mime, forCover && i === 0);
    }
  }

  private isSettingsInterestSelected(opt: DiscoverInterestOption): boolean {
    const sel = this.shell.discoverStore.selectedInterests;
    if (opt.dimension === 'category') {
      return sel.category.indexOf(opt.value) >= 0;
    }
    if (opt.dimension === 'era') {
      return sel.era.indexOf(opt.value) >= 0;
    }
    return sel.script.indexOf(opt.value) >= 0;
  }

  private selectTabByIndex(index: number): void {
    if (index < 0 || index >= PRIMARY_TABS.length) {
      return;
    }
    if (PRIMARY_TABS[index].id === this.shell.activeTab) {
      return;
    }
    const next = this.tabBounceCounters.slice();
    next[index] = next[index] + 1;
    this.tabBounceCounters = next;
    ArtVennHaptics.trigger('selection_tick');
    this.shell.selectTab(PRIMARY_TABS[index].id);
  }

  @Builder
  PaperBackdrop() {
    Image(this.isDark ? $r('app.media.artvenn_paper_dark_tile') : $r('app.media.artvenn_paper_light_tile'))
      .width('100%')
      .height('100%')
      .objectRepeat(ImageRepeat.XY)
      .objectFit(ImageFit.None)
      .backgroundColor(this.palette.paper)
  }

  @Builder
  StatusBannerRow() {
    if (this.shell.statusBanner.length > 0) {
      Row() {
        Row({ space: 10 }) {
          SymbolGlyph($r('sys.symbol.info_circle'))
            .fontSize(16)
            .fontColor([this.palette.seal])
          Text(this.shell.statusBanner)
            .fontSize(13)
            .fontColor(this.palette.ink)
            .maxLines(3)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .layoutWeight(1)
          if (this.shell.pendingExternalLinkFallbackUrl.length > 0) {
            Button('浏览器打开')
              .type(ButtonType.Capsule)
              .backgroundColor(this.palette.sealWash)
              .fontColor(this.palette.seal)
              .fontSize(12)
              .height(34)
              .accessibilityText('在系统浏览器中打开该链接')
              .onClick(() => {
                const target = this.shell.pendingExternalLinkFallbackUrl;
                this.shell.dismissStatusBanner();
                this.openExternalUrl(target);
              })
          }
          HdsCircularIconButton({
            symbol: $r('sys.symbol.xmark'),
            label: '关闭提示横幅',
            isDark: this.isDark,
            highContrast: this.shell.highContrast,
            buttonSizeVp: 32,
            iconSizeFp: 14,
            onTap: () => {
              this.shell.dismissStatusBanner();
            }
          })
        }
        .width('100%')
        .padding({ left: 16, right: 12, top: 8, bottom: 8 })
        .borderRadius(18)
        .backgroundColor(this.palette.raised)
        .backgroundBlurStyle(this.shell.highContrast ? BlurStyle.NONE : BlurStyle.COMPONENT_THICK)
        .shadow(this.isDark ? undefined : ShadowStyle.OUTER_DEFAULT_SM)
      }
      .width('100%')
      .padding({
        left: (this.hasPushedDestination || !this.useVerticalTabRail ? ART_VENN_WINDOW_INSETS.leftVp : this.effectiveRailWidthVp) + 16,
        right: ART_VENN_WINDOW_INSETS.rightVp + 16,
        top: ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 6
      })
      .hitTestBehavior(HitTestMode.Transparent)
      .zIndex(100)
    }
  }

  private discussionTabIndex(): number {
    if (this.shell.discussionSubTab === 'threads') {
      return 1;
    }
    if (this.shell.discussionSubTab === 'articles') {
      return 2;
    }
    return 0;
  }

  @Builder
  DiscussionSurface() {
    Stack({ alignContent: Alignment.TopStart }) {
      // 3-page horizontal Swiper across `资讯 · 话题 · 专题` driving HdsStretchingTabStrip 1:1
      Swiper(this.discussionSwiperController) {
        NewsArticlesListView({
          store: this.shell.newsStore,
          isDark: this.isDark,
          qaShowcaseEnabled: this.isDebugQaShowcase,
          resolveMediaUrl: (rawSrc: string) => this.resolveSafeMedia(rawSrc),
          onOpenArticle: (articleId: string) => {
            this.shell.openArticleReaderWithHistory(articleId, false);
          },
          onEnableQaShowcase: this.canOfferOneTapQaShowcase ? () => {
            this.enableFullQaShowcase();
          } : undefined
        })

        ThreadsScreen({
          store: this.shell.threadsStore,
          isDark: this.isDark,
          isSignedIn: this.shell.isSignedIn(),
          qaShowcaseEnabled: this.isDebugQaShowcase,
          resolveMediaUrl: (rawSrc: string) => this.resolveSafeMedia(rawSrc),
          onRequestSignIn: () => {
            this.shell.openAuthFlow();
          },
          onOpenWork: (workId: string, titleHint: string) => {
            this.shell.openPublishedWorkPage(workId, titleHint);
          },
          onOpenWorkColophon: (workId: string, titleHint: string) => {
            this.shell.openPublishedWorkPage(workId, titleHint, 'colophon');
          },
          onParticipateThread: (thread: ThreadSummary) => {
            this.shell.openComposerForThread(thread);
          },
          onReportThread: (threadId: string) => {
            this.shell.openReportSheet('thread', threadId);
          },
          onEnableQaShowcase: this.canOfferOneTapQaShowcase ? () => {
            this.enableFullQaShowcase();
          } : undefined
        })

        CollectionsListView({
          store: this.shell.newsStore,
          isDark: this.isDark,
          qaShowcaseEnabled: this.isDebugQaShowcase,
          resolveMediaUrl: (rawSrc: string) => this.resolveSafeMedia(rawSrc),
          onOpenCollection: (collectionId: string) => {
            this.shell.openCollectionWithHistory(collectionId);
          },
          onEnableQaShowcase: this.canOfferOneTapQaShowcase ? () => {
            this.enableFullQaShowcase();
          } : undefined
        })
      }
      .index(this.discussionTabIndex())
      .loop(false)
      .indicator(false)
      .cachedCount(2)
      .disableSwipe(
        this.shell.discussionSubTab === 'threads' &&
        this.shell.threadsStore.selectedThread !== undefined &&
        !ART_VENN_ADAPTIVE.supportsTwoLeafLayout
      )
      .effectMode(EdgeEffect.Spring)
      .curve(resolveSmoothSpringCurve(this.shell.reduceMotion))
      .duration(this.shell.reduceMotion ? 0 : 260)
      .onGestureSwipe((index: number, extraInfo: SwiperAnimationEvent) => {
        const w = Math.max(260, this.contentPaneWidthVp);
        this.discussionSwiping = true;
        this.discussionSwipeProgress = Math.max(0, Math.min(2, index - extraInfo.currentOffset / w));
      })
      .onAnimationStart((_index: number, targetIndex: number) => {
        this.discussionSwiping = false;
        this.discussionSwipeProgress = targetIndex;
      })
      .onAnimationEnd((idx: number) => {
        this.discussionSwiping = false;
        this.discussionSwipeProgress = idx;
      })
      .onChange((idx: number) => {
        ArtVennHaptics.trigger('selection_tick');
        this.discussionSwiping = false;
        this.discussionSwipeProgress = idx;
        const nextId: DiscussionSubTab = idx === 1 ? 'threads' : (idx === 2 ? 'articles' : 'news');
        this.shell.selectDiscussionSubTab(nextId);
      })
      .width('100%')
      .height('100%')

      // Single Unified Top Bar (ArtVenn v0.3 §G.4: Tabs ARE the top bar — hidden only when pushed full-screen on compact screens)
      if (!(this.shell.discussionSubTab === 'threads' && this.shell.threadsStore.selectedThread !== undefined && !ART_VENN_ADAPTIVE.supportsTwoLeafLayout)) {
        Column({ space: 0 }) {
          Row({ space: this.isNarrowCompactShell ? 4 : 6 }) {
            Scroll() {
              HdsStretchingTabStrip({
                options: DISCUSSION_STRETCHING_TABS,
                selectedId: this.shell.discussionSubTab,
                progress: this.discussionSwipeProgress,
                isDragging: this.discussionSwiping,
                isDark: this.isDark,
                reduceMotion: this.shell.reduceMotion,
                itemWidthVp: this.discussionTabItemWidthVp,
                onSelect: (id: string, logicalIdx: number) => {
                  this.discussionSwiping = false;
                  this.discussionSwipeProgress = logicalIdx;
                  this.shell.selectDiscussionSubTab(id as DiscussionSubTab);
                  this.discussionSwiperController.changeIndex(logicalIdx, !this.shell.reduceMotion);
                }
              })
            }
            .scrollable(ScrollDirection.Horizontal)
            .scrollBar(BarState.Off)
            .layoutWeight(1)

            if (this.shell.discussionSubTab === 'news') {
              Row() {
                HdsCircularIconButton({
                  symbol: $r('sys.symbol.slider_horizontal_2'),
                  label: '栏目筛选',
                  isDark: this.isDark,
                  highContrast: this.shell.highContrast,
                  active: this.shell.newsStore.presentationFilter !== 'all',
                  buttonSizeVp: this.isNarrowCompactShell ? 34 : 36,
                  iconSizeFp: 16,
                  onTap: () => {}
                })
              }
              .bindMenu([
                {
                  value: this.shell.newsStore.presentationFilter === 'all' ? '✓ 全部内容' : '全部内容',
                  action: () => {
                    this.shell.newsStore.setPresentationFilter('all');
                  }
                },
                {
                  value: this.shell.newsStore.presentationFilter === 'news' ? '✓ 资讯报道' : '资讯报道',
                  action: () => {
                    this.shell.newsStore.setPresentationFilter('news');
                  }
                },
                {
                  value: this.shell.newsStore.presentationFilter === 'academic' ? '✓ 研究专论' : '研究专论',
                  action: () => {
                    this.shell.newsStore.setPresentationFilter('academic');
                  }
                }
              ])
            }

            Stack({ alignContent: Alignment.TopEnd }) {
              HdsCircularIconButton({
                symbol: $r('sys.symbol.bell'),
                label: '消息',
                isDark: this.isDark,
                highContrast: this.shell.highContrast,
                buttonSizeVp: this.isNarrowCompactShell ? 34 : 36,
                iconSizeFp: 17,
                onTap: () => {
                  this.shell.openMessagesHub();
                }
              })
              if ((this.shell.inboxStore.unread.total + this.shell.dmStore.unreadConversations) > 0) {
                Row()
                  .width(8)
                  .height(8)
                  .borderRadius(4)
                  .backgroundColor(this.palette.seal)
                  .margin({ top: 2, right: 2 })
              }
            }

            HdsCircularIconButton({
              symbol: $r('sys.symbol.plus'),
              label: this.shell.discussionSubTab === 'threads' ? '提出话题' : '撰写专题',
              isDark: this.isDark,
              highContrast: this.shell.highContrast,
              prominent: true,
              buttonSizeVp: this.isNarrowCompactShell ? 34 : 36,
              iconSizeFp: 17,
              onTap: () => {
                if (this.shell.discussionSubTab === 'threads') {
                  if (!this.shell.isSignedIn()) {
                    this.shell.openAuthFlow();
                  } else {
                    this.shell.threadsStore.errorMessage = '';
                    this.shell.threadsStore.proposeErrorMessage = '';
                    this.shell.threadsStore.proposeSheetOpen = true;
                  }
                } else {
                  this.shell.openArticleEditor();
                }
              }
            })
          }
          .width('100%')
          .padding({
            left: (this.useVerticalTabRail ? 0 : ART_VENN_WINDOW_INSETS.leftVp) + Math.max(10, ART_VENN_ADAPTIVE.sideMarginVp - 4),
            right: ART_VENN_WINDOW_INSETS.rightVp + (this.isNarrowCompactShell ? 12 : ART_VENN_ADAPTIVE.sideMarginVp),
            top: ART_VENN_WINDOW_INSETS.topBarPadVp,
            bottom: 2
          })
          .backgroundColor(this.shell.highContrast ? this.palette.paper : (this.isDark ? '#F024231F' : '#F2F4F0E6'))

          Row()
            .width('100%')
            .height(8)
            .linearGradient({
              angle: 180,
              colors: [
                [this.isDark ? '#8824231F' : '#88F4F0E6', 0.0],
                [this.isDark ? '#0024231F' : '#00F4F0E6', 1.0]
              ]
            })
            .hitTestBehavior(HitTestMode.None)
        }
        .width('100%')
      }
    }
    .width('100%')
    .height('100%')
  }

  @Builder
  TimelineSurface() {
    TimelineScreen({
      store: this.shell.timelineStore,
      calligraphyMode: this.shell.feedLayout === 'calligraphy',
      isDark: this.isDark,
      highContrast: this.shell.highContrast,
      reduceMotion: this.shell.reduceMotion,
      qaShowcaseEnabled: this.isDebugQaShowcase,
      resolveMediaUrl: (rawSrc: string) => this.resolveSafeMedia(rawSrc),
      onOpenCatalog: (catalogId: string, titleHint: string) => {
        this.shell.openCatalogWorkPage(catalogId, titleHint);
      },
      onOpenWork: (workId: string, titleHint: string) => {
        this.shell.openPublishedWorkPage(workId, titleHint);
      },
      onPostToTimelineEntry: (entryId: string, entryTitle: string) => {
        this.shell.openComposerForTimelineEntry(entryId, entryTitle);
      },
      onEnableQaShowcase: this.canOfferOneTapQaShowcase ? () => {
        this.enableFullQaShowcase();
      } : undefined
    })
  }

  @Builder
  MeSurface() {
    if (this.shell.activeAccount !== undefined && this.shell.isSignedIn()) {
      ProfileScreen({
        store: this.shell.ownProfileStore,
        isDark: this.isDark,
        highContrast: this.shell.highContrast,
        reduceMotion: this.shell.reduceMotion,
        qaShowcaseEnabled: this.isDebugQaShowcase,
        viewportWidthVp: this.contentPaneWidthVp,
        unreadMessageCount: this.shell.inboxStore.unread.total + this.shell.dmStore.unreadConversations,
        draftCount: this.shell.composerStore.drafts.length,
        resolveMediaUrl: (rawSrc: string) => this.resolveSafeMedia(rawSrc),
        onOpenSettings: () => {
          this.shell.openSettings();
        },
        onOpenMessages: () => {
          this.shell.openMessagesHub();
        },
        onOpenComposer: () => {
          this.shell.openComposerNew();
        },
        onOpenArticleEditor: () => {
          this.shell.openArticleEditor();
        },
        onOpenAccountSwitcher: () => {
          this.shell.openAccountSecurity();
        },
        onOpenAvatarEditor: () => {
          this.shell.avatarEditorOpen = true;
        },
        onOpenCoverEditor: () => {
          this.shell.coverEditorOpen = true;
        },
        onOpenWork: (workId: string, titleHint: string) => {
          this.shell.openPublishedWorkPage(workId, titleHint);
        },
        onOpenCatalog: (catalogId: string, titleHint: string) => {
          this.shell.openCatalogWorkPage(catalogId, titleHint);
        },
        onOpenAuthor: (authorId: string) => {
          this.shell.openAuthorProfile(authorId);
        },
        onDarkCoverBackdropChange: (overDark: boolean) => {
          this.ownProfileCoverDark = overDark;
        }
      })
    } else {
      HdsNavigation(this.meNavStack) {
        Scroll(this.meGuestScroller) {
          Column({ space: 18 }) {
            // HarmonyOS 6 elevated rounded account hero card (20 vp radius)
            Column({ space: 16 }) {
              Row({ space: 14 }) {
                Column() {
                  SymbolGlyph($r('sys.symbol.person_crop_circle_fill_1'))
                    .fontSize(46)
                    .fontColor([this.palette.seal, this.palette.sealWash])
                    .renderingStrategy(SymbolRenderingStrategy.MULTIPLE_OPACITY)
                }
                .width(58)
                .height(58)
                .borderRadius(29)
                .justifyContent(FlexAlign.Center)
                .alignItems(HorizontalAlign.Center)
                .backgroundColor(this.palette.sealWash)

                Column({ space: 4 }) {
                  Text(this.shell.activeAccount?.status === 'reauth_required' ? '需重新验证登录' : '登录由于艺')
                    .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                    .fontSize(21)
                    .fontColor(this.palette.ink)
                  Text(
                    this.shell.activeAccount?.status === 'reauth_required'
                      ? `账户 ${this.shell.activeAccount.displayName} 登录状态已过期`
                      : '同步书架收藏、题跋互动、头像背景编辑与多账户安全切换'
                  )
                    .fontSize(13)
                    .lineHeight(19)
                    .fontColor(this.palette.inkSecond)
                }
                .alignItems(HorizontalAlign.Start)
                .layoutWeight(1)
              }
              .width('100%')

              Flex({ wrap: FlexWrap.Wrap, alignItems: ItemAlign.Center, space: { main: LengthMetrics.vp(10), cross: LengthMetrics.vp(8) } }) {
                Button('登录 / 注册')
                  .type(ButtonType.Capsule)
                  .backgroundColor(this.palette.seal)
                  .fontColor(this.palette.onSeal)
                  .fontSize(14)
                  .height(42)
                  .constraintSize({ minWidth: 132 })
                  .flexGrow(1)
                  .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.96 })
                  .onClick(() => {
                    ArtVennHaptics.trigger('selection_tick');
                    this.shell.openAuthFlow();
                  })

                if (this.shell.heldAccountCount > 0) {
                  Button(`切换账户 (${this.shell.heldAccountCount})`)
                    .type(ButtonType.Capsule)
                    .backgroundColor(this.palette.slot)
                    .fontColor(this.palette.ink)
                    .fontSize(14)
                    .height(42)
                    .constraintSize({ minWidth: 112 })
                    .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.96 })
                    .onClick(() => {
                      this.shell.openAccountSecurity();
                    })
                }
              }
              .width('100%')
            }
            .width('100%')
            .padding(20)
            .borderRadius(HDS_CARD_RADIUS_VP)
            .backgroundColor(this.palette.raised)
            .shadow(this.isDark ? undefined : ShadowStyle.OUTER_DEFAULT_XS)

            // Quick HarmonyOS 6 HdsListItemCard entries
            Column({ space: 8 }) {
              HdsSectionHeader({ title: '常用功能', isDark: this.isDark })
              HdsListItemCard({
                prefixItem: new PrefixIcon({
                  iconValue: { symbol: new SymbolGlyphModifier($r('sys.symbol.gearshape')).fontColor([this.palette.seal]) }
                }),
                textItem: {
                  primaryText: { text: '外观、排布与偏好设置' },
                  secondaryText: { text: '浅深宣纸、书法横卷、无障碍与推荐偏好' }
                },
                suffixItem: new SuffixArrow(),
                cardBackgroundColor: this.palette.raised,
                cardBorderRadius: HDS_CARD_RADIUS_VP,
                onClick: () => {
                  ArtVennHaptics.trigger('selection_tick');
                  this.shell.openSettings();
                }
              })
              HdsListItemCard({
                prefixItem: new PrefixIcon({
                  iconValue: { symbol: new SymbolGlyphModifier($r('sys.symbol.bell')).fontColor([this.palette.ink]) }
                }),
                textItem: {
                  primaryText: { text: '消息中心' },
                  secondaryText: { text: '实时通知与书友私信' }
                },
                suffixItem: new SuffixArrow(),
                cardBackgroundColor: this.palette.raised,
                cardBorderRadius: HDS_CARD_RADIUS_VP,
                onClick: () => {
                  ArtVennHaptics.trigger('selection_tick');
                  this.shell.openMessagesHub();
                }
              })
            }
            .width('100%')

            // Local device favorites grouped card
            Column({ space: 8 }) {
              HdsSectionHeader({
                title: `本机收藏（${this.shell.guestFavoriteKeys.length}）`,
                isDark: this.isDark
              })
              if (this.shell.guestFavoriteKeys.length === 0) {
                Column({ space: 8 }) {
                  SymbolGlyph($r('sys.symbol.bookmark'))
                    .fontSize(28)
                    .fontColor([this.palette.inkThird])
                  Text('在作品页点按「收藏」即可暂存至本机书架')
                    .fontSize(13)
                    .fontColor(this.palette.inkSecond)
                  Text('登录后自动合并到账户，清除应用数据可能移除本机收藏。')
                    .fontSize(12)
                    .fontColor(this.palette.inkThird)
                    .textAlign(TextAlign.Center)
                }
                .width('100%')
                .padding({ left: 20, right: 20, top: 24, bottom: 24 })
                .borderRadius(HDS_CARD_RADIUS_VP)
                .backgroundColor(this.palette.raised)
              } else {
                Column({ space: 8 }) {
                  ForEach(this.shell.guestFavoriteKeys, (key: string) => {
                    HdsListItemCard({
                      prefixItem: new PrefixIcon({
                        iconValue: { symbol: new SymbolGlyphModifier($r('sys.symbol.bookmark_fill')).fontColor([this.palette.seal]) }
                      }),
                      textItem: {
                        primaryText: { text: key.startsWith('catalog:') ? key.slice('catalog:'.length) : key },
                        secondaryText: { text: key.startsWith('catalog:') ? '碑帖档案' : '社区作品' }
                      },
                      suffixItem: new SuffixTextAndArrow({ text: '展阅' }),
                      cardBackgroundColor: this.palette.raised,
                      cardBorderRadius: HDS_CARD_RADIUS_VP,
                      onClick: () => {
                        if (key.startsWith('catalog:')) {
                          this.shell.openCatalogWorkPage(key.slice('catalog:'.length));
                        } else if (key.startsWith('work:')) {
                          this.shell.openPublishedWorkPage(key.slice('work:'.length));
                        }
                      }
                    })
                  }, (key: string) => `fav_${key}`)
                }
                .width('100%')
              }
            }
            .width('100%')
          }
          .width('100%')
          .constraintSize({ maxWidth: HARMONY_SPACING.readingContainerMaxVp })
          .padding({
            left: (this.useVerticalTabRail ? 0 : ART_VENN_WINDOW_INSETS.leftVp) + ART_VENN_ADAPTIVE.sideMarginVp,
            right: ART_VENN_WINDOW_INSETS.rightVp + ART_VENN_ADAPTIVE.sideMarginVp,
            top: ART_VENN_WINDOW_INSETS.topVp + 64,
            bottom: ART_VENN_WINDOW_INSETS.floatingTabClearanceVp
          })
        }
        .width('100%')
        .height('100%')
        .edgeEffect(EdgeEffect.Spring)
        .scrollBar(BarState.Off)
        .align(Alignment.Top)
      }
      .mode(NavigationMode.Stack)
      .titleMode(HdsNavigationTitleMode.MINI)
      .bindToScrollable([this.meGuestScroller])
      .ignoreLayoutSafeArea(
        [LayoutSafeAreaType.SYSTEM],
        [LayoutSafeAreaEdge.TOP, LayoutSafeAreaEdge.BOTTOM, LayoutSafeAreaEdge.START, LayoutSafeAreaEdge.END]
      )
      .titleBar({
        avoidLayoutSafeArea: true,
        padding: {
          start: LengthMetrics.vp((this.useVerticalTabRail ? 0 : ART_VENN_WINDOW_INSETS.leftVp) + ART_VENN_ADAPTIVE.sideMarginVp),
          end: LengthMetrics.vp(ART_VENN_WINDOW_INSETS.rightVp + ART_VENN_ADAPTIVE.sideMarginVp)
        },
        style: buildHdsTitleBarStyle(this.palette, this.isDark, this.shell.highContrast),
        content: {
          title: { mainTitle: '我' },
          menu: {
            value: [
              {
                content: {
                  label: '设置',
                  icon: new SymbolGlyphModifier($r('sys.symbol.gearshape')).fontColor([this.palette.ink]),
                  action: () => {
                    ArtVennHaptics.trigger('selection_tick');
                    this.shell.openSettings();
                  }
                }
              }
            ]
          }
        }
      })
      .width('100%')
      .height('100%')
    }
  }

  @Builder
  DiscoverTabContent() {
    DiscoverScreen({
      store: this.shell.discoverStore,
      feedLayout: this.shell.feedLayout,
      backendOrigin: this.shell.config.backendOrigin,
      allowLoopbackHttp: this.shell.config.allowLoopbackHttp,
      isDark: this.isDark,
      highContrast: this.shell.highContrast,
      reduceMotion: this.shell.reduceMotion,
      qaShowcaseEnabled: this.isDebugQaShowcase,
      isSignedIn: this.shell.isSignedIn(),
      currentAccountId: this.shell.activeAccount?.accountId ?? '',
      personalizationOff: this.shell.personalizationOff,
      stageWidthVp: Math.max(280, this.contentPaneWidthVp - ART_VENN_ADAPTIVE.sideMarginVp * 2),
      initialScrollIndex: this.shell.readTabScrollIndex('discover'),
      onScrollIndexChanged: (idx: number) => {
        this.shell.saveTabScrollIndex('discover', idx);
      },
      onOpenItem: (item: DiscoverItem, openColophon: boolean, startInscribe?: boolean) => {
        this.shell.openDiscoverItem(item, openColophon, startInscribe === true);
      },
      onOpenAuthor: (authorId: string) => {
        this.shell.openAuthorProfile(authorId);
      },
      onQuickFavorite: (item: DiscoverItem) => {
        this.shell.quickToggleFavoriteFromFeed(item);
      },
      onQuickShare: (item: DiscoverItem) => {
        this.shell.shareContentItem(item.target.type, item.target.id, item.title);
      },
      onToggleLayout: () => {
        this.shell.toggleFeedLayout();
      },
      onTogglePersonalization: () => {
        this.shell.setPersonalizationOff(!this.shell.personalizationOff);
      },
      onOpenCatalogSearch: () => {
        this.shell.openCatalogSearchFromFeed();
      },
      onOpenSettings: () => {
        this.shell.openSettings();
      },
      onOpenPrivacy: () => {
        this.openExternalPolicy('/policies/privacy');
      },
      onOpenComposer: () => {
        this.shell.openComposerNew();
      },
      onRequireSignIn: () => {
        this.shell.openAuthFlow();
      },
      onEnableQaShowcase: this.canOfferOneTapQaShowcase ? () => {
        this.enableFullQaShowcase();
      } : undefined
    })
  }

  @Builder
  CatalogTabContent() {
    CatalogScreen({
      store: this.shell.catalogStore,
      backendOrigin: this.shell.config.backendOrigin,
      allowLoopbackHttp: this.shell.config.allowLoopbackHttp,
      isDark: this.isDark,
      highContrast: this.shell.highContrast,
      reduceMotion: this.shell.reduceMotion,
      qaShowcaseEnabled: this.isDebugQaShowcase,
      viewportWidthVp: this.contentPaneWidthVp,
      initialScrollIndex: this.shell.readTabScrollIndex('catalog'),
      onScrollIndexChanged: (idx: number) => {
        this.shell.saveTabScrollIndex('catalog', idx);
      },
      onOpenCatalog: (catalogId: string, titleHint: string) => {
        this.shell.openCatalogWorkPage(catalogId, titleHint);
      },
      onEnableQaShowcase: this.canOfferOneTapQaShowcase ? () => {
        this.enableFullQaShowcase();
      } : undefined
    })
  }

  @Builder
  FloatingTabItem(tab: TabNavSpec, idx: number) {
    Column({ space: this.useVerticalTabRail ? 4 : 2 }) {
      SymbolGlyph(this.shell.activeTab === tab.id ? tab.activeSymbol : tab.symbol)
        .fontSize(this.useVerticalTabRail ? 22 : 20)
        .fontColor([
          this.shell.activeTab === tab.id
            ? (this.isOverDarkOwnProfileCover && !this.isDark ? '#DD866B' : this.palette.seal)
            : (this.isOverDarkOwnProfileCover && !this.isDark ? '#CFC8BC' : this.palette.inkThird)
        ])
        .renderingStrategy(SymbolRenderingStrategy.SINGLE)
        .symbolEffect(
          new BounceSymbolEffect(EffectScope.WHOLE, EffectDirection.UP),
          this.tabBounceCounters[idx]
        )
      Text(tab.label)
        .fontFamily(ArtVennFontRegistry.resolveFamily('interface'))
        .fontSize(this.useVerticalTabRail ? 11 : 10)
        .maxFontScale(1.35)
        .fontWeight(this.shell.activeTab === tab.id ? FontWeight.Medium : FontWeight.Normal)
        .fontColor(
          this.shell.activeTab === tab.id
            ? (this.isOverDarkOwnProfileCover && !this.isDark ? '#DD866B' : this.palette.seal)
            : (this.isOverDarkOwnProfileCover && !this.isDark ? '#E7E1D6' : this.palette.inkSecond)
        )
        .maxLines(1)
        .textOverflow({ overflow: TextOverflow.Clip })
    }
    .id(`tab_${tab.id}`)
    .accessibilityText(`${tab.label}标签页${this.shell.activeTab === tab.id ? '，已选中' : ''}`)
    .width(this.useVerticalTabRail ? (this.activeRailWidthVp - 12) : '100%')
    .height(this.useVerticalTabRail ? 58 : '100%')
    .constraintSize({ minHeight: 44 })
    .borderRadius(this.useVerticalTabRail ? 14 : 0)
    .backgroundColor(
      this.useVerticalTabRail && this.shell.activeTab === tab.id
        ? this.palette.sealWash
        : Color.Transparent
    )
    .animation(
      this.useVerticalTabRail && !this.shell.reduceMotion
        ? { curve: resolveSnappySpringCurve(false) }
        : undefined
    )
    .margin(
      this.useVerticalTabRail
        ? {
            left: ART_VENN_WINDOW_INSETS.leftVp,
            top: idx === 0 ? ART_VENN_WINDOW_INSETS.verticalRailTopInsetVp() : 0,
            bottom: idx === 4 ? ART_VENN_WINDOW_INSETS.verticalRailBottomInsetVp() : 0
          }
        : undefined
    )
    .justifyContent(FlexAlign.Center)
    .alignItems(HorizontalAlign.Center)
  }

  @Builder
  AdaptiveHdsTabsShell() {
    Stack({ alignContent: Alignment.Top }) {
      // Single Continuous HarmonyOS 6 `HdsTabs` across ALL breakpoints (zero TabContent remount on fold/unfold!):
      // - `xs/sm` (<600vp folded): Floating bottom optical-material capsule (`BarPosition.End`, `barOverlap: true`)
      // - `md` (600–839vp book-fold unfolded): Compact 68vp left vertical navigation rail (`BarPosition.Start`, `vertical: true`)
      // - `lg/xl` (>=840vp tri-fold/tablet): Spacious 84vp left vertical navigation rail
      HdsTabs({
        index: this.activeTabIndex,
        controller: this.hdsTabsController
      }) {
        TabContent() {
          this.DiscoverTabContent()
        }
        .tabBar(this.FloatingTabItem(PRIMARY_TABS[0], 0))

        TabContent() {
          this.DiscussionSurface()
        }
        .tabBar(this.FloatingTabItem(PRIMARY_TABS[1], 1))

        TabContent() {
          this.CatalogTabContent()
        }
        .tabBar(this.FloatingTabItem(PRIMARY_TABS[2], 2))

        TabContent() {
          this.TimelineSurface()
        }
        .tabBar(this.FloatingTabItem(PRIMARY_TABS[3], 3))

        TabContent() {
          this.MeSurface()
        }
        .tabBar(this.FloatingTabItem(PRIMARY_TABS[4], 4))
      }
      .vertical(this.useVerticalTabRail)
      .barPosition(this.useVerticalTabRail ? BarPosition.Start : BarPosition.End)
      .barOverlap(!this.useVerticalTabRail)
      .barWidth(this.useVerticalTabRail ? this.effectiveRailWidthVp : this.floatingCapsuleWidthVp)
      .barHeight(this.useVerticalTabRail ? '100%' : 50)
      .scrollable(false)
      .animationDuration(0)
      .blurStrategy(this.shell.highContrast ? BlurStrategy.DISABLE : BlurStrategy.ADAPTIVE)
      .barBackgroundColor(
        this.useVerticalTabRail
          ? (this.shell.highContrast ? this.palette.grouped : (this.isDark ? '#E62B2925' : '#EBF8F5ED'))
          : (
              this.isOverDarkOwnProfileCover
                ? (this.shell.highContrast ? '#1B1A17' : '#BA1B1A17')
                : (this.shell.highContrast ? this.palette.paper : (this.isDark ? '#CC2B2925' : '#D9FCFAF5'))
            )
      )
      .barFloatingStyle(
        this.useVerticalTabRail
          ? undefined
          : {
              barWidth: {
                smallWidth: this.floatingCapsuleWidthVp,
                mediumWidth: this.floatingCapsuleWidthVp,
                largeWidth: this.floatingCapsuleWidthVp
              },
              barSideMargin: this.floatingCapsuleSideMarginVp,
              barBottomMargin: ART_VENN_WINDOW_INSETS.floatingTabBottomMarginVp,
              barOpacity: 0.96,
              lightColor: this.palette.seal,
              gradientMask: {
                maskColor: this.isOverDarkOwnProfileCover ? '#1A1917' : this.palette.paper,
                maskHeight: Math.max(58, ART_VENN_WINDOW_INSETS.floatingTabBottomMarginVp + 46)
              },
              systemMaterialEffect: this.shell.highContrast
                ? { materialType: hdsMaterial.MaterialType.NONE }
                : {
                    materialType: hdsMaterial.MaterialType.IMMERSIVE,
                    materialLevel: hdsMaterial.MaterialLevel.EXQUISITE
                  }
            }
      )
      .ignoreLayoutSafeArea(
        [LayoutSafeAreaType.SYSTEM],
        [LayoutSafeAreaEdge.TOP, LayoutSafeAreaEdge.BOTTOM, LayoutSafeAreaEdge.START, LayoutSafeAreaEdge.END]
      )
      .onChange((index: number) => {
        this.selectTabByIndex(index);
      })
      .width('100%')
      .height('100%')

      // Crisp 0.5vp vertical divider rule hugging the left navigation rail on unfolded foldables
      if (this.useVerticalTabRail) {
        Column()
          .width(0.5)
          .height('100%')
          .backgroundColor(this.palette.borderRule)
          .position({ x: this.effectiveRailWidthVp, y: 0 })
          .hitTestBehavior(HitTestMode.None)
      }
    }
    .width('100%')
    .height('100%')
  }

  @Builder
  PrivacyToggleCard(label: string, field: 'favorites' | 'likes' | 'followers' | 'following', current: PrivacyVisibility) {
    HdsListItemCard({
      textItem: {
        primaryText: { text: label },
        secondaryText: { text: current === 'public' ? '公开可见' : '仅自己可见' }
      },
      suffixItem: new SuffixSwitch({
        isCheck: current === 'public',
        selectColor: this.palette.seal,
        onChange: (checked: boolean) => {
          ArtVennHaptics.trigger('toggle_on');
          this.shell.ownProfileStore.updatePrivacyField(field, checked ? 'public' : 'private');
        }
      }),
      cardBackgroundColor: this.palette.raised,
      cardBorderRadius: HDS_CARD_RADIUS_VP
    })
  }

  @Builder
  SettingsSheetContent() {
    Scroll() {
      Column({ space: 18 }) {
        // Section 1: Account & Security (`HdsListItemCard`)
        Column({ space: 8 }) {
          HdsSectionHeader({ title: '账号与安全', isDark: this.isDark })
          if (this.shell.activeAccount !== undefined) {
            HdsListItemCard({
              prefixItem: new PrefixIcon({
                iconValue: { symbol: new SymbolGlyphModifier($r('sys.symbol.person_shield_1')).fontColor([this.palette.seal]) }
              }),
              textItem: {
                primaryText: { text: this.shell.activeAccount.displayName },
                secondaryText: { text: `@${this.shell.activeAccount.handle} · 本机 ${this.shell.heldAccountCount} / 3 账户` }
              },
              suffixItem: new SuffixTextAndArrow({ text: '管理' }),
              cardBackgroundColor: this.palette.raised,
              cardBorderRadius: HDS_CARD_RADIUS_VP,
              onClick: () => {
                this.shell.openAccountSecurity();
              }
            })
          } else {
            HdsListItemCard({
              prefixItem: new PrefixIcon({
                iconValue: { symbol: new SymbolGlyphModifier($r('sys.symbol.person_crop_circle_fill_1')).fontColor([this.palette.seal]) }
              }),
              textItem: {
                primaryText: { text: '登录或注册由于艺账号' },
                secondaryText: { text: '支持多账户 HUKS 硬件加密隔离' }
              },
              suffixItem: new SuffixArrow(),
              cardBackgroundColor: this.palette.raised,
              cardBorderRadius: HDS_CARD_RADIUS_VP,
              onClick: () => {
                this.shell.settingsSheetOpen = false;
                this.shell.openAuthFlow();
              }
            })
          }
        }
        .width('100%')

        // Section 2: Profile & Privacy (signed-in)
        if (this.shell.activeAccount !== undefined && this.shell.isSignedIn()) {
          Column({ space: 8 }) {
            HdsSectionHeader({ title: '个人资料与隐私', isDark: this.isDark })
            Row({ space: 8 }) {
              Button('编辑资料')
                .type(ButtonType.Capsule)
                .backgroundColor(this.palette.raised)
                .fontColor(this.palette.ink)
                .fontSize(13)
                .height(38)
                .layoutWeight(1)
                .onClick(() => {
                  this.shell.settingsSheetOpen = false;
                  this.shell.ownProfileStore.openEditSheet();
                })
              Button('更换头像')
                .type(ButtonType.Capsule)
                .backgroundColor(this.palette.raised)
                .fontColor(this.palette.ink)
                .fontSize(13)
                .height(38)
                .layoutWeight(1)
                .onClick(() => {
                  this.shell.settingsSheetOpen = false;
                  this.shell.avatarEditorOpen = true;
                })
              Button('更换封面')
                .type(ButtonType.Capsule)
                .backgroundColor(this.palette.raised)
                .fontColor(this.palette.ink)
                .fontSize(13)
                .height(38)
                .layoutWeight(1)
                .onClick(() => {
                  this.shell.settingsSheetOpen = false;
                  this.shell.coverEditorOpen = true;
                })
            }
            .width('100%')

            if (this.shell.ownProfileStore.profile !== undefined) {
              this.PrivacyToggleCard('收藏列表公开', 'favorites', this.shell.ownProfileStore.profile.privacy.favorites)
              this.PrivacyToggleCard('喜欢列表公开', 'likes', this.shell.ownProfileStore.profile.privacy.likes)
              this.PrivacyToggleCard('关注列表公开', 'following', this.shell.ownProfileStore.profile.privacy.following)
              this.PrivacyToggleCard('粉丝列表公开', 'followers', this.shell.ownProfileStore.profile.privacy.followers)
            }

            HdsListItemCard({
              prefixItem: new PrefixIcon({
                iconValue: { symbol: new SymbolGlyphModifier($r('sys.symbol.eye_slash')).fontColor([this.palette.inkSecond]) }
              }),
              textItem: { primaryText: { text: '已屏蔽账户' } },
              suffixItem: new SuffixArrow(),
              cardBackgroundColor: this.palette.raised,
              cardBorderRadius: HDS_CARD_RADIUS_VP,
              onClick: () => {
                this.shell.settingsSheetOpen = false;
                this.shell.ownProfileStore.openRelationshipList('blocks');
              }
            })
          }
          .width('100%')
        }

        // Section 3: Appearance & Layout (HarmonyOS 6 `HdsSegmentControl` inside 20 vp rounded card)
        Column({ space: 8 }) {
          HdsSectionHeader({ title: '外观与排布', isDark: this.isDark })
          Column({ space: 14 }) {
            Column({ space: 6 }) {
              Text('宣纸主题')
                .fontSize(13)
                .fontColor(this.palette.inkSecond)
                .width('100%')
              HdsSegmentControl({
                options: THEME_SEGMENTS,
                selectedId: this.shell.themePreference,
                isDark: this.isDark,
                reduceMotion: this.shell.reduceMotion,
                onSelect: (id: string) => {
                  this.shell.setTheme(id as ThemePreference);
                }
              })
            }
            .width('100%')

            Column({ space: 6 }) {
              Text('发现流排布')
                .fontSize(13)
                .fontColor(this.palette.inkSecond)
                .width('100%')
              HdsSegmentControl({
                options: LAYOUT_SEGMENTS,
                selectedId: this.shell.feedLayout,
                isDark: this.isDark,
                reduceMotion: this.shell.reduceMotion,
                onSelect: (id: string) => {
                  this.shell.setFeedLayout(id as FeedLayoutPreference);
                }
              })
            }
            .width('100%')

            Text(`断点 ${ART_VENN_ADAPTIVE.widthBreakpoint}/${ART_VENN_ADAPTIVE.heightBreakpoint}（${Math.round(ART_VENN_ADAPTIVE.windowWidthVp)} × ${Math.round(ART_VENN_ADAPTIVE.windowHeightVp)} vp）· ${ART_VENN_ADAPTIVE.isHoverMode ? '悬停态' : (ART_VENN_ADAPTIVE.useVerticalTabRail ? '展开双页' : '单手外屏')} · 字号 ${this.shell.fontSizeScale}×`)
              .fontSize(11)
              .fontColor(this.palette.inkThird)
              .width('100%')
          }
          .width('100%')
          .padding(16)
          .borderRadius(HDS_CARD_RADIUS_VP)
          .backgroundColor(this.palette.raised)
        }
        .width('100%')

        // Section 4: Accessibility & Motion (`HdsListItemCard` + `SuffixSwitch`)
        Column({ space: 8 }) {
          HdsSectionHeader({ title: '无障碍与视觉材质', isDark: this.isDark })
          HdsListItemCard({
            prefixItem: new PrefixIcon({
              iconValue: { symbol: new SymbolGlyphModifier($r('sys.symbol.wand_and_stars_fill')).fontColor([this.palette.ink]) }
            }),
            textItem: {
              primaryText: { text: '减弱动态效果' },
              secondaryText: { text: '关闭弹簧与悬停过渡动效，优先瞬时切换' }
            },
            suffixItem: new SuffixSwitch({
              isCheck: this.shell.reduceMotion,
              selectColor: this.palette.seal,
              onChange: (isOn: boolean) => {
                this.shell.setReduceMotion(isOn);
              }
            }),
            cardBackgroundColor: this.palette.raised,
            cardBorderRadius: HDS_CARD_RADIUS_VP
          })
          HdsListItemCard({
            prefixItem: new PrefixIcon({
              iconValue: { symbol: new SymbolGlyphModifier($r('sys.symbol.eye')).fontColor([this.palette.ink]) }
            }),
            textItem: {
              primaryText: { text: '高对比度界面' },
              secondaryText: { text: '以不透明宣纸底面与清晰界线替代光学毛玻璃' }
            },
            suffixItem: new SuffixSwitch({
              isCheck: this.shell.highContrast,
              selectColor: this.palette.seal,
              onChange: (isOn: boolean) => {
                this.shell.setHighContrast(isOn);
              }
            }),
            cardBackgroundColor: this.palette.raised,
            cardBorderRadius: HDS_CARD_RADIUS_VP
          })
        }
        .width('100%')

        // Section 5: Recommendation & Interests
        Column({ space: 8 }) {
          HdsSectionHeader({
            title: '推荐与偏好',
            actionLabel: '清除偏好',
            isDark: this.isDark,
            onAction: () => {
              this.shell.clearDiscoverInterests();
            }
          })
          HdsListItemCard({
            prefixItem: new PrefixIcon({
              iconValue: { symbol: new SymbolGlyphModifier($r('sys.symbol.discover')).fontColor([this.palette.seal]) }
            }),
            textItem: {
              primaryText: { text: '个性化发现推荐' },
              secondaryText: { text: '关闭后按基础公共流展示，且不发送偏好' }
            },
            suffixItem: new SuffixSwitch({
              isCheck: !this.shell.personalizationOff,
              selectColor: this.palette.seal,
              onChange: (isOn: boolean) => {
                ArtVennHaptics.trigger('toggle_on');
                this.shell.setPersonalizationOff(!isOn);
              }
            }),
            cardBackgroundColor: this.palette.raised,
            cardBorderRadius: HDS_CARD_RADIUS_VP
          })

          Column({ space: 10 }) {
            if (this.shell.discoverStore.interestOptionsLoading) {
              Row({ space: 8 }) {
                LoadingProgress().width(16).height(16).color(this.palette.seal)
                Text('正在读取推荐偏好项…').fontSize(12).fontColor(this.palette.inkThird)
              }
              .width('100%')
            } else if (this.shell.discoverStore.interestOptions.length > 0) {
              Flex({ wrap: FlexWrap.Wrap }) {
                ForEach(this.shell.discoverStore.interestOptions, (opt: DiscoverInterestOption) => {
                  Text(opt.label)
                    .fontSize(13)
                    .fontColor(this.isSettingsInterestSelected(opt) ? this.palette.onSeal : this.palette.inkSecond)
                    .padding({ left: 12, right: 12, top: 7, bottom: 7 })
                    .margin({ right: 8, bottom: 8 })
                    .borderRadius(16)
                    .backgroundColor(this.isSettingsInterestSelected(opt) ? this.palette.seal : this.palette.slot)
                    .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.95 })
                    .onClick(() => {
                      ArtVennHaptics.trigger('toggle_on');
                      this.shell.toggleDiscoverInterestAndRefresh(opt.dimension as InterestDimension, opt.value);
                    })
                }, (opt: DiscoverInterestOption) => `set_int_${opt.dimension}:${opt.value}`)
              }
              .width('100%')
            } else {
              Row({ space: 10 }) {
                Text(
                  this.shell.discoverStore.interestOptionsError.length > 0
                    ? this.shell.discoverStore.interestOptionsError
                    : '尚未载入推荐偏好项'
                )
                  .fontSize(12)
                  .fontColor(this.palette.inkThird)
                  .layoutWeight(1)
                Button('重试')
                  .type(ButtonType.Capsule)
                  .backgroundColor(this.palette.sealWash)
                  .fontColor(this.palette.seal)
                  .fontSize(12)
                  .height(30)
                  .onClick(() => {
                    this.shell.discoverStore.ensureInterestOptionsLoaded(true);
                  })
              }
              .width('100%')
            }
          }
          .width('100%')
          .padding(14)
          .borderRadius(HDS_CARD_RADIUS_VP)
          .backgroundColor(this.palette.raised)
        }
        .width('100%')

        // Section 6: Creation, Messages, Moderation & Policies (`HdsListItemCard`)
        Column({ space: 8 }) {
          HdsSectionHeader({ title: '创作、消息与服务', isDark: this.isDark })
          if (this.shell.isSignedIn()) {
            HdsListItemCard({
              prefixItem: new PrefixIcon({
                iconValue: { symbol: new SymbolGlyphModifier($r('sys.symbol.square_and_pencil')).fontColor([this.palette.seal]) }
              }),
              textItem: { primaryText: { text: '专题创作与草稿' } },
              suffixItem: new SuffixArrow(),
              cardBackgroundColor: this.palette.raised,
              cardBorderRadius: HDS_CARD_RADIUS_VP,
              onClick: () => {
                this.shell.openArticleEditor();
              }
            })
            HdsListItemCard({
              prefixItem: new PrefixIcon({
                iconValue: { symbol: new SymbolGlyphModifier($r('sys.symbol.link')).fontColor([this.palette.ink]) }
              }),
              textItem: { primaryText: { text: 'AI 协作授权管理' } },
              suffixItem: new SuffixArrow(),
              cardBackgroundColor: this.palette.raised,
              cardBorderRadius: HDS_CARD_RADIUS_VP,
              onClick: () => {
                this.shell.openAgentOAuthConnections();
              }
            })
          }
          HdsListItemCard({
            prefixItem: new PrefixIcon({
              iconValue: { symbol: new SymbolGlyphModifier($r('sys.symbol.bell')).fontColor([this.palette.ink]) }
            }),
            textItem: { primaryText: { text: '消息中心（通知与私信）' } },
            suffixItem: new SuffixArrow(),
            cardBackgroundColor: this.palette.raised,
            cardBorderRadius: HDS_CARD_RADIUS_VP,
            onClick: () => {
              this.shell.openMessagesHub();
            }
          })
          HdsListItemCard({
            prefixItem: new PrefixIcon({
              iconValue: { symbol: new SymbolGlyphModifier($r('sys.symbol.flag')).fontColor([this.palette.ink]) }
            }),
            textItem: { primaryText: { text: '我的举报与申诉' } },
            suffixItem: new SuffixArrow(),
            cardBackgroundColor: this.palette.raised,
            cardBorderRadius: HDS_CARD_RADIUS_VP,
            onClick: () => {
              this.shell.openModerationCenter();
            }
          })
          HdsListItemCard({
            prefixItem: new PrefixIcon({
              iconValue: { symbol: new SymbolGlyphModifier($r('sys.symbol.envelope')).fontColor([this.palette.ink]) }
            }),
            textItem: { primaryText: { text: '意见反馈' } },
            suffixItem: new SuffixArrow(),
            cardBackgroundColor: this.palette.raised,
            cardBorderRadius: HDS_CARD_RADIUS_VP,
            onClick: () => {
              this.shell.openFeedbackSheet();
            }
          })
          if (this.shell.isSignedIn()) {
            HdsListItemCard({
              prefixItem: new PrefixIcon({
                iconValue: { symbol: new SymbolGlyphModifier($r('sys.symbol.trash')).fontColor([this.palette.seal]) }
              }),
              textItem: { primaryText: { text: '注销当前账号' } },
              suffixItem: new SuffixArrow({ color: this.palette.seal }),
              cardBackgroundColor: this.palette.raised,
              cardBorderRadius: HDS_CARD_RADIUS_VP,
              onClick: () => {
                this.shell.openAccountDeletion();
              }
            })
          }
        }
        .width('100%')

        // Section 7: Policies
        Column({ space: 8 }) {
          HdsSectionHeader({ title: '协议与规范', isDark: this.isDark })
          this.PolicyCard('服务条款', '/policies/terms')
          this.PolicyCard('隐私政策', '/policies/privacy')
          this.PolicyCard('社区规则', '/policies/community')
          this.PolicyCard('举报、投诉与申诉', '/policies/reporting')
        }
        .width('100%')

        // Section 8: Debug-only QA Switcher (strictly locked out when BuildProfile.DEBUG === false)
        if (this.shell.isQaAvailable()) {
          Column({ space: 8 }) {
            HdsSectionHeader({ title: '由于艺 QA（仅开发态）', isDark: this.isDark, accent: true })
            Column({ space: 10 }) {
              Flex({ wrap: FlexWrap.Wrap }) {
                ForEach(getQaScenarioOptions(this.shell.config.environment, this.shell.isDebugBuild).slice(), (opt: QaScenarioOption) => {
                  Text(opt.label)
                    .fontSize(12)
                    .fontWeight(this.shell.qaScenario === opt.id ? FontWeight.Medium : FontWeight.Normal)
                    .fontColor(this.shell.qaScenario === opt.id ? this.palette.onSeal : this.palette.inkSecond)
                    .padding({ left: 12, right: 12, top: 7, bottom: 7 })
                    .margin({ right: 8, bottom: 8 })
                    .borderRadius(16)
                    .backgroundColor(this.shell.qaScenario === opt.id ? this.palette.seal : this.palette.slot)
                    .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.95 })
                    .onClick(() => {
                      ArtVennHaptics.trigger('selection_tick');
                      this.shell.applyQaScenario(opt.id);
                      this.shell.settingsSheetOpen = false;
                    })
                }, (opt: QaScenarioOption) => opt.id)
              }
              .width('100%')
            }
            .width('100%')
            .padding(14)
            .borderRadius(HDS_CARD_RADIUS_VP)
            .backgroundColor(this.palette.raised)
          }
          .width('100%')
        }
      }
      .padding({ left: 16, right: 16, top: 8, bottom: 40 })
    }
    .width('100%')
    .height('100%')
    .edgeEffect(EdgeEffect.Spring)
    .backgroundColor(this.palette.paper)
  }

  @Builder
  PolicyCard(label: string, path: string) {
    HdsListItemCard({
      prefixItem: new PrefixIcon({
        iconValue: { symbol: new SymbolGlyphModifier($r('sys.symbol.doc_text')).fontColor([this.palette.inkThird]) }
      }),
      textItem: { primaryText: { text: label } },
      suffixItem: new SuffixArrow(),
      cardBackgroundColor: this.palette.raised,
      cardBorderRadius: HDS_CARD_RADIUS_VP,
      onClick: () => {
        this.openExternalPolicy(path);
      }
    })
  }

  @Builder
  AuthSheetBuilder() {
    AuthFlowSheet({
      store: this.shell.authFlowStore,
      isDark: this.isDark,
      onOpenPolicy: (path: string) => {
        this.openExternalPolicy(path);
      },
      onComplete: () => {
        this.shell.authSheetOpen = false;
      }
    })
  }

  @Builder
  AccountSecuritySheetBuilder() {
    AccountSecurityScreen({
      store: this.shell.accountSecurityStore,
      isDark: this.isDark,
      onRequestAddAccount: () => {
        this.shell.accountSecuritySheetOpen = false;
        this.shell.openAuthFlow();
      }
    })
  }

  @Builder
  AvatarEditorSheetBuilder() {
    AvatarEditorSheet({
      store: this.shell.avatarEditorStore,
      previewDisplayName: this.shell.ownProfileStore.profile?.displayName ?? this.shell.activeAccount?.displayName ?? '书友',
      previewStudioName: this.shell.ownProfileStore.profile?.studioName ?? this.shell.activeAccount?.studioName ?? '',
      isDark: this.isDark,
      qaShowcaseEnabled: this.isDebugQaShowcase,
      onPickPhoto: () => {
        this.pickPhotoForAvatar();
      },
      onSaved: () => {
        this.shell.avatarEditorOpen = false;
        this.shell.refreshOwnProfile();
      }
    })
  }

  @Builder
  CoverEditorSheetBuilder() {
    CoverEditorSheet({
      store: this.shell.coverEditorStore,
      previewDisplayName: this.shell.ownProfileStore.profile?.displayName ?? this.shell.activeAccount?.displayName ?? '书友',
      previewStudioName: this.shell.ownProfileStore.profile?.studioName ?? this.shell.activeAccount?.studioName ?? '',
      previewBio: this.shell.ownProfileStore.profile?.bio ?? '临池学书，尤嗜汉隶摩崖与晋唐行草。',
      isDark: this.isDark,
      qaShowcaseEnabled: this.isDebugQaShowcase,
      onPickPhoto: () => {
        this.pickPhotoForCover();
      },
      onSaved: () => {
        this.shell.coverEditorOpen = false;
        this.shell.refreshOwnProfile();
      }
    })
  }

  @Builder
  MessagesSheetBuilder() {
    MessagesHubScreen({
      inboxStore: this.shell.inboxStore,
      dmStore: this.shell.dmStore,
      currentAccountId: this.shell.activeAccount?.accountId ?? '',
      isDark: this.isDark,
      onOpenNotificationTarget: (type: DiscussionTargetType, id: string, commentId?: string) => {
        this.shell.openNotificationTarget(type, id, commentId);
      },
      onOpenReportingInbox: () => {
        this.shell.openModerationCenter();
      }
    })
  }

  @Builder
  FeedbackSheetBuilder() {
    FeedbackSheet({
      store: this.shell.feedbackStore,
      isDark: this.isDark,
      onSubmitted: () => {
        this.shell.feedbackSheetOpen = false;
        this.shell.statusBanner = '感谢反馈，我们已收到您的建议。';
      }
    })
  }

  @Builder
  ModerationSheetBuilder() {
    ModerationCenterScreen({
      store: this.shell.moderationStore,
      isAppealSessionActive: this.shell.appealSessionStore.isSignedInForAppeal(),
      isDark: this.isDark,
      onOpenAppealSignIn: () => {
        this.shell.openAppealSignIn();
      }
    })
  }

  @Builder
  ReportSheetBuilder() {
    ReportSheet({
      store: this.shell.moderationStore,
      isDark: this.isDark,
      onSubmitted: () => {
        this.shell.reportSheetOpen = false;
        this.shell.statusBanner = '举报已提交，可在「我的举报与申诉」查看进展。';
      }
    })
  }

  @Builder
  AppealSignInSheetBuilder() {
    AppealSignInSheet({
      store: this.shell.appealSessionStore,
      isDark: this.isDark,
      onSignedInForAppeal: () => {
        this.shell.appealSignInSheetOpen = false;
        this.shell.openModerationCenter(true);
      }
    })
  }

  @Builder
  AccountDeletionSheetBuilder() {
    AccountDeletionSheet({
      store: this.shell.accountDeletionStore,
      isDark: this.isDark,
      onFinished: () => {
        this.shell.accountDeletionSheetOpen = false;
        this.shell.accountDeletionStore.reset();
      }
    })
  }

  @Builder
  AgentOAuthSheetBuilder() {
    AgentOAuthSheet({
      store: this.shell.agentOAuthStore,
      isDark: this.isDark,
      onClose: () => {
        this.shell.agentOAuthSheetOpen = false;
      }
    })
  }

  @Computed
  get activeModalSheetKind(): string {
    if (this.shell.agentOAuthSheetOpen) {
      return 'agent_oauth';
    }
    if (this.shell.accountDeletionSheetOpen) {
      return 'account_deletion';
    }
    if (this.shell.appealSignInSheetOpen) {
      return 'appeal_sign_in';
    }
    if (this.shell.reportSheetOpen) {
      return 'report';
    }
    if (this.shell.moderationSheetOpen) {
      return 'moderation';
    }
    if (this.shell.feedbackSheetOpen) {
      return 'feedback';
    }
    if (this.shell.messagesSheetOpen) {
      return 'messages';
    }
    if (this.shell.coverEditorOpen) {
      return 'cover_editor';
    }
    if (this.shell.avatarEditorOpen) {
      return 'avatar_editor';
    }
    if (this.shell.accountSecuritySheetOpen) {
      return 'account_security';
    }
    if (this.shell.authSheetOpen) {
      return 'auth';
    }
    if (this.shell.settingsSheetOpen) {
      return 'settings';
    }
    return '';
  }

  private activeModalSheetDetents(): [SheetSize] | [SheetSize, SheetSize] {
    switch (this.activeModalSheetKind) {
      case 'avatar_editor':
      case 'cover_editor':
      case 'messages':
      case 'moderation':
      case 'account_deletion':
      case 'agent_oauth':
        return [SheetSize.LARGE];
      default:
        return [SheetSize.MEDIUM, SheetSize.LARGE];
    }
  }

  private activeModalSheetTitle(): string {
    switch (this.activeModalSheetKind) {
      case 'agent_oauth': return 'AI 写作协作授权';
      case 'account_deletion': return '注销账号';
      case 'appeal_sign_in': return '受限账号申诉登录';
      case 'report': return '举报与投诉';
      case 'moderation': return '我的举报与申诉';
      case 'feedback': return '意见反馈';
      case 'messages': return '消息中心';
      case 'cover_editor': return '编辑主页背景';
      case 'avatar_editor': return '编辑头像';
      case 'account_security': return '账户与安全';
      case 'auth': return '登录与注册';
      case 'settings': return '设置';
      default: return '';
    }
  }

  private closeActiveModalSheet(): void {
    const kind = this.activeModalSheetKind;
    if (kind === 'agent_oauth') {
      this.shell.agentOAuthStore.closeEphemeralWeb();
      this.shell.agentOAuthSheetOpen = false;
    } else if (kind === 'account_deletion') {
      this.shell.accountDeletionSheetOpen = false;
      this.shell.accountDeletionStore.reset();
    } else if (kind === 'appeal_sign_in') {
      this.shell.appealSignInSheetOpen = false;
    } else if (kind === 'report') {
      this.shell.reportSheetOpen = false;
    } else if (kind === 'moderation') {
      this.shell.moderationSheetOpen = false;
    } else if (kind === 'feedback') {
      this.shell.feedbackSheetOpen = false;
    } else if (kind === 'messages') {
      this.shell.messagesSheetOpen = false;
    } else if (kind === 'cover_editor') {
      this.shell.coverEditorOpen = false;
    } else if (kind === 'avatar_editor') {
      this.shell.avatarEditorOpen = false;
    } else if (kind === 'account_security') {
      this.shell.accountSecuritySheetOpen = false;
      this.shell.syncAccountHeaderState();
    } else if (kind === 'auth') {
      this.shell.authSheetOpen = false;
    } else if (kind === 'settings') {
      this.shell.settingsSheetOpen = false;
    }
  }

  @Builder
  ActiveModalSheetContent() {
    if (this.activeModalSheetKind === 'agent_oauth') {
      this.AgentOAuthSheetBuilder()
    } else if (this.activeModalSheetKind === 'account_deletion') {
      this.AccountDeletionSheetBuilder()
    } else if (this.activeModalSheetKind === 'appeal_sign_in') {
      this.AppealSignInSheetBuilder()
    } else if (this.activeModalSheetKind === 'report') {
      this.ReportSheetBuilder()
    } else if (this.activeModalSheetKind === 'moderation') {
      this.ModerationSheetBuilder()
    } else if (this.activeModalSheetKind === 'feedback') {
      this.FeedbackSheetBuilder()
    } else if (this.activeModalSheetKind === 'messages') {
      this.MessagesSheetBuilder()
    } else if (this.activeModalSheetKind === 'cover_editor') {
      this.CoverEditorSheetBuilder()
    } else if (this.activeModalSheetKind === 'avatar_editor') {
      this.AvatarEditorSheetBuilder()
    } else if (this.activeModalSheetKind === 'account_security') {
      this.AccountSecuritySheetBuilder()
    } else if (this.activeModalSheetKind === 'auth') {
      this.AuthSheetBuilder()
    } else if (this.activeModalSheetKind === 'settings') {
      this.SettingsSheetContent()
    }
  }

  @Builder
  NavDestinationBuilder(name: string, _param: Object) {
    HdsNavDestination() {
      if (name === 'work_page') {
        WorkPageScreen({
          store: this.shell.workPageStore,
          colophonStore: this.shell.colophonStore,
          isCalligraphyMode: this.shell.feedLayout === 'calligraphy',
          isSignedIn: this.shell.isSignedIn(),
          isDark: this.isDark,
          highContrast: this.shell.highContrast,
          qaShowcaseEnabled: this.isDebugQaShowcase,
          isHalfFolded: ART_VENN_ADAPTIVE.isHoverMode,
          reduceMotion: this.shell.reduceMotion,
          resolveMediaUrl: (rawSrc: string) => this.resolveSafeMedia(rawSrc),
          onBack: () => {
            this.shell.closeWorkPage();
          },
          onShare: (title: string, id: string) => {
            this.shell.shareContentItem(this.shell.workPageStore.targetType, id, title);
          },
          onOpenUrl: (url: string) => {
            this.openExternalUrl(url);
          },
          onOpenAuthor: (authorId: string) => {
            this.shell.openAuthorProfile(authorId);
          },
          onRequireSignIn: () => {
            this.shell.openAuthFlow();
          },
          onOpenColophonSheet: () => {
            this.shell.openColophonForCurrentWork();
          },
          onReportComment: (commentId: string) => {
            this.shell.openReportSheet('comment', commentId);
          },
          onEditWork: (workId: string) => {
            this.shell.openComposerToEditWork(workId);
          },
          onToggleWorkVisibility: (workId: string, nextVis: 'public' | 'self') => {
            this.shell.toggleOwnedWorkVisibility(workId, nextVis);
          },
          onDeleteWork: (workId: string) => {
            this.shell.deleteOwnedWork(workId);
          },
          onOpenTimelineEntry: (entryId: string) => {
            this.shell.openTimelineEntryFromContent(entryId);
          }
        })
      } else if (name === 'author_profile') {
        ProfileScreen({
          store: this.shell.viewedAuthorProfileStore,
          isDark: this.isDark,
          highContrast: this.shell.highContrast,
          reduceMotion: this.shell.reduceMotion,
          qaShowcaseEnabled: this.isDebugQaShowcase,
          viewportWidthVp: Math.max(280, ART_VENN_ADAPTIVE.windowWidthVp - ART_VENN_WINDOW_INSETS.leftVp - ART_VENN_WINDOW_INSETS.rightVp),
          resolveMediaUrl: (rawSrc: string) => this.resolveSafeMedia(rawSrc),
          onOpenDirectMessageToAuthor: (author: AuthorProfile) => {
            this.shell.openDirectMessageToAuthor(author.id);
          },
          onOpenWork: (workId: string, titleHint: string) => {
            this.shell.openPublishedWorkPage(workId, titleHint);
          },
          onOpenCatalog: (catalogId: string, titleHint: string) => {
            this.shell.openCatalogWorkPage(catalogId, titleHint);
          },
          onOpenAuthor: (authorId: string) => {
            this.shell.openAuthorProfile(authorId);
          },
          onBack: () => {
            this.shell.closeAuthorProfile();
          },
          onDarkCoverBackdropChange: (overDark: boolean) => {
            this.visitorProfileCoverDark = overDark;
          }
        })
      } else if (name === 'article_reader') {
        ArticleReaderScreen({
          store: this.shell.newsStore,
          colophonStore: this.shell.colophonStore,
          isCalligraphyMode: this.shell.feedLayout === 'calligraphy',
          isSignedIn: this.shell.isSignedIn(),
          isDark: this.isDark,
          isHalfFolded: ART_VENN_ADAPTIVE.isHoverMode,
          reduceMotion: this.shell.reduceMotion,
          qaShowcaseEnabled: this.isDebugQaShowcase,
          resolveMediaUrl: (rawSrc: string) => this.resolveSafeMedia(rawSrc),
          onBack: () => {
            this.shell.popTopSurface();
          },
          onOpenUrl: (url: string) => {
            this.openExternalUrl(url);
          },
          onOpenCatalog: (catalogId: string, titleHint: string) => {
            this.shell.closeEditorialOverlays();
            this.shell.openCatalogWorkPage(catalogId, titleHint);
          },
          onOpenColophon: (articleId: string, title: string) => {
            this.shell.openArticleColophon(articleId, title);
          },
          onOpenAuthor: (authorId: string) => {
            this.shell.closeEditorialOverlays();
            this.shell.openAuthorProfile(authorId);
          },
          onRequireSignIn: () => {
            this.shell.openAuthFlow();
          },
          onReportComment: (commentId: string) => {
            this.shell.openReportSheet('comment', commentId);
          }
        })
      } else if (name === 'collection_detail') {
        CollectionDetailScreen({
          store: this.shell.newsStore,
          isDark: this.isDark,
          qaShowcaseEnabled: this.isDebugQaShowcase,
          resolveMediaUrl: (rawSrc: string) => this.resolveSafeMedia(rawSrc),
          onBack: () => {
            this.shell.popTopSurface();
          },
          onOpenArticle: (articleId: string) => {
            this.shell.openArticleReaderWithHistory(articleId, false);
          },
          onOpenCatalog: (catalogId: string, titleHint: string) => {
            this.shell.newsStore.closeCollectionDetail();
            this.shell.openCatalogWorkPage(catalogId, titleHint);
          }
        })
      } else if (name === 'composer') {
        ComposerScreen({
          store: this.shell.composerStore,
          authorDisplayName: this.shell.activeAccount?.displayName ?? '书友',
          authorStudioName: this.shell.activeAccount?.studioName ?? '',
          isDark: this.isDark,
          qaShowcaseEnabled: this.isDebugQaShowcase,
          resolveMediaUrl: (rawSrc: string) => this.resolveSafeMedia(rawSrc),
          onPickPhotos: () => {
            this.pickPhotosForComposer();
          },
          onAddQaSamplePhoto: this.isDebugQaShowcase ? () => {
            this.addQaSamplePhotoToComposer();
          } : undefined,
          onClose: () => {
            this.shell.closeComposer();
          },
          onPublished: (workId: string) => {
            this.shell.closeComposer();
            this.shell.discoverStore.loadInitial(true);
            this.shell.threadsStore.loadThreads(true);
            this.shell.timelineStore.refreshPostCounts();
            this.shell.refreshOwnProfile();
            this.shell.openPublishedWorkPage(workId);
          }
        })
      } else if (name === 'article_editor') {
        ArticleEditorScreen({
          store: this.shell.articleAuthoringStore,
          authorDisplayName: this.shell.activeAccount?.displayName ?? '作者',
          isDark: this.isDark,
          qaShowcaseEnabled: this.isDebugQaShowcase,
          resolveMediaUrl: (rawSrc: string) => this.resolveSafeMedia(rawSrc),
          onPickLocalPhoto: (forCover: boolean) => {
            this.pickLocalPhotoForArticle(forCover);
          },
          onSearchCatalog: (query: string) => this.shell.searchCatalogForArticle(query),
          onClose: () => {
            this.shell.newsStore.loadArticles(true);
            this.shell.closeArticleEditor();
          }
        })
      }
    }
    .hideTitleBar(true)
    .ignoreLayoutSafeArea(
      [LayoutSafeAreaType.SYSTEM],
      [LayoutSafeAreaEdge.TOP, LayoutSafeAreaEdge.BOTTOM, LayoutSafeAreaEdge.START, LayoutSafeAreaEdge.END]
    )
    .backgroundColor(this.palette.paper)
    .onBackPressed((): boolean => {
      return this.handleNativeDestinationBack(name);
    })
  }

  build() {
    Stack({ alignContent: Alignment.TopStart }) {
      this.PaperBackdrop()

      // Official HarmonyOS 6 `HdsNavigation` root router with zero-remount adaptive `HdsTabs`
      HdsNavigation(this.navPathStack) {
        this.AdaptiveHdsTabsShell()
      }
      .mode(NavigationMode.Stack)
      .hideTitleBar(true)
      .ignoreLayoutSafeArea(
        [LayoutSafeAreaType.SYSTEM],
        [LayoutSafeAreaEdge.TOP, LayoutSafeAreaEdge.BOTTOM, LayoutSafeAreaEdge.START, LayoutSafeAreaEdge.END]
      )
      .navDestination(this.NavDestinationBuilder)
      .width('100%')
      .height('100%')

      // Root-level overlay banner stays visible above both Home tabs and pushed HdsNavDestination screens
      this.StatusBannerRow()
    }
    .id('artvennShellRoot')
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
    .expandSafeArea(
      [SafeAreaType.SYSTEM, SafeAreaType.CUTOUT],
      [SafeAreaEdge.TOP, SafeAreaEdge.BOTTOM, SafeAreaEdge.START, SafeAreaEdge.END]
    )
    .onAppear(() => {
      this.syncSystemBarAppearance();
      this.shell.onPostFirstFrameAppear();
    })
    .onAreaChange((_oldArea: Area, newArea: Area) => {
      const nextW = sanitizeDimensionVp(Number(newArea.width));
      const nextH = sanitizeDimensionVp(Number(newArea.height));
      if (Math.abs(nextW - this.containerWidthVp) >= 1 || Math.abs(nextH - this.containerHeightVp) >= 1) {
        this.containerWidthVp = nextW;
        this.containerHeightVp = nextH;
        let sysWidthBp: AdaptiveWidthBreakpoint | undefined = undefined;
        let sysHeightBp: AdaptiveHeightBreakpoint | undefined = undefined;
        try {
          const uiCtx = this.getUIContext();
          sysWidthBp = mapSystemWidthBreakpoint(uiCtx.getWindowWidthBreakpoint() as number);
          sysHeightBp = mapSystemHeightBreakpointEnum(
            uiCtx.getWindowHeightBreakpoint() as number,
            nextW,
            nextH
          );
        } catch {
          // Safe fallback when UIContext is unavailable (e.g., headless preview/test).
        }
        ART_VENN_ADAPTIVE.updateGeometry(nextW, nextH, sysWidthBp, sysHeightBp);
        ART_VENN_WINDOW_INSETS.setFloatingBottomBarActive(!ART_VENN_ADAPTIVE.useVerticalTabRail);
        this.shell.updateWindowGeometry(nextW, nextH, ART_VENN_ADAPTIVE.widthBreakpoint);
      }
    })
    .bindSheet($$this.modalSheetPresented, this.ActiveModalSheetContent(), {
      detents: this.activeModalSheetDetents(),
      preferType: ART_VENN_ADAPTIVE.sheetPreferType,
      enableHoverMode: true,
      hoverModeArea: HoverModeAreaType.BOTTOM_SCREEN,
      title: { title: this.activeModalSheetTitle() },
      backgroundColor: this.palette.paper,
      dragBar: true,
      onWillDismiss: (dismissSheetAction: DismissSheetAction) => {
        if (
          this.activeModalSheetKind === 'agent_oauth' &&
          this.shell.agentOAuthStore.ephemeralResumeUrl.length > 0
        ) {
          this.shell.agentOAuthStore.closeEphemeralWeb();
          return;
        }
        dismissSheetAction.dismiss();
      },
      onDisappear: () => {
        if (!this.modalSheetPresented) {
          this.closeActiveModalSheet();
        }
      }
    })
  }
}
