import { common, Want } from '@kit.AbilityKit';
import {
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HARMONY_TYPOGRAPHY,
  HarmonyPalette,
  resolveGlassSurface,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import {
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
  QA_SCENARIO_OPTIONS,
  QaScenarioOption,
  isQaEnabledForEnvironment
} from '@artvenn/feature-qa';
import { DiscoverScreen } from '@artvenn/feature-discover';
import { CatalogScreen } from '@artvenn/feature-catalog';
import { WorkPageScreen } from '@artvenn/feature-workpage';
import { AccountSecurityScreen, AuthFlowSheet } from '@artvenn/feature-auth';
import {
  AvatarEditorSheet,
  CoverEditorSheet,
  ProfileScreen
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
  ShellMetrics,
  computeShellMetrics,
  sanitizeDimensionVp
} from '../adaptive/LayoutMetrics';
import {
  AppShellState,
  DiscussionSubTab,
  PrimaryTabId,
  connectAppShellState
} from '../state/AppShellState';

interface TabNavItem {
  readonly id: PrimaryTabId;
  readonly label: string;
  readonly glyph: string;
}

const PRIMARY_TABS: TabNavItem[] = [
  { id: 'discover', label: '发现', glyph: '◈' },
  { id: 'news', label: '近闻', glyph: '◎' },
  { id: 'catalog', label: '碑帖', glyph: '⊞' },
  { id: 'timeline', label: '时间轴', glyph: '⋮' },
  { id: 'me', label: '我', glyph: '○' }
];

@Entry
@ComponentV2
struct Index {
  @Local private shell: AppShellState = connectAppShellState();
  @Local private containerWidthVp: number = 0;
  @Local private containerHeightVp: number = 0;

  @Computed
  get metrics(): ShellMetrics {
    const w = this.containerWidthVp > 0 ? this.containerWidthVp : this.shell.windowWidthVp;
    const h = this.containerHeightVp > 0 ? this.containerHeightVp : this.shell.windowHeightVp;
    return computeShellMetrics(w, h);
  }

  @Computed
  get isDark(): boolean {
    return this.shell.isEffectiveDark();
  }

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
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
    if (this.shell.articleEditorOpen) {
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
      this.shell.closeArticleEditor();
      return true;
    }
    if (this.shell.composerOpen) {
      if (this.shell.composerStore.photoEditOpen) {
        this.shell.composerStore.photoEditOpen = false;
        return true;
      }
      if (this.shell.composerStore.sealConfirmOpen) {
        this.shell.composerStore.sealConfirmOpen = false;
        return true;
      }
      this.shell.composerStore.leaveComposerCleanly();
      this.shell.closeComposer();
      return true;
    }
    if (this.shell.reportSheetOpen) {
      this.shell.reportSheetOpen = false;
      return true;
    }
    if (this.shell.appealSignInSheetOpen) {
      this.shell.appealSignInSheetOpen = false;
      return true;
    }
    if (this.shell.accountDeletionSheetOpen) {
      this.shell.accountDeletionSheetOpen = false;
      return true;
    }
    if (this.shell.moderationSheetOpen) {
      this.shell.moderationSheetOpen = false;
      return true;
    }
    if (this.shell.feedbackSheetOpen) {
      this.shell.feedbackSheetOpen = false;
      return true;
    }
    if (this.shell.messagesSheetOpen) {
      this.shell.messagesSheetOpen = false;
      return true;
    }
    if (this.shell.avatarEditorOpen) {
      this.shell.avatarEditorOpen = false;
      return true;
    }
    if (this.shell.coverEditorOpen) {
      this.shell.coverEditorOpen = false;
      return true;
    }
    if (this.shell.authSheetOpen) {
      this.shell.authSheetOpen = false;
      return true;
    }
    if (this.shell.accountSecuritySheetOpen) {
      this.shell.accountSecuritySheetOpen = false;
      return true;
    }
    if (this.shell.settingsSheetOpen) {
      this.shell.settingsSheetOpen = false;
      return true;
    }
    if (this.shell.newsStore.articleReaderOpen) {
      if (this.shell.newsStore.articleColophonOpen) {
        this.shell.newsStore.articleColophonOpen = false;
        return true;
      }
      this.shell.newsStore.closeArticleReader();
      return true;
    }
    if (this.shell.newsStore.collectionDetailOpen) {
      this.shell.newsStore.closeCollectionDetail();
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
    if (this.shell.workPageOpen) {
      this.shell.closeWorkPage();
      return true;
    }
    if (this.shell.viewingAuthorProfileId.length > 0) {
      this.shell.closeAuthorProfile();
      return true;
    }
    if (this.shell.activeTab === 'catalog' && this.shell.catalogStore.searchOpen) {
      this.shell.catalogStore.closeSearch();
      return true;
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
      Row({ space: 10 }) {
        Text(this.shell.statusBanner)
          .fontSize(12)
          .fontColor(this.palette.inkSecond)
          .layoutWeight(1)
        Text('知道了')
          .fontSize(12)
          .fontColor(this.palette.seal)
          .onClick(() => {
            this.shell.dismissStatusBanner();
          })
      }
      .width('100%')
      .padding({ left: 16, right: 16, top: 8, bottom: 8 })
      .backgroundColor(this.palette.grouped)
      .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
    }
  }

  @Builder
  DiscussionInterimSurface() {
    Column() {
      Row() {
        Row({ space: 22 }) {
          this.DiscussionTabPill('news', '近闻')
          this.DiscussionTabPill('threads', '话题')
          this.DiscussionTabPill('articles', '专题')
        }
        .layoutWeight(1)

        if (this.shell.discussionSubTab !== 'threads') {
          Text('写专题')
            .fontSize(13)
            .fontColor(this.palette.onSeal)
            .padding({ left: 12, right: 12, top: 6, bottom: 6 })
            .borderRadius(HARMONY_RADII.capsuleVp)
            .backgroundColor(this.palette.seal)
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.shell.openArticleEditor();
            })
        }
      }
      .width('100%')
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 14, bottom: 12 })

      if (this.shell.discussionSubTab === 'threads') {
        Column() {
          ThreadsScreen({
            store: this.shell.threadsStore,
            isDark: this.isDark,
            isSignedIn: this.shell.isSignedIn(),
            onRequestSignIn: () => {
              this.shell.openAuthFlow();
            },
            onOpenWork: (workId: string, titleHint: string) => {
              this.shell.openPublishedWorkPage(workId, titleHint);
            },
            onParticipateThread: (thread: ThreadSummary) => {
              this.shell.openComposerForThread(thread);
            },
            onReportThread: (threadId: string) => {
              this.shell.openReportSheet('thread', threadId);
            }
          })
        }
        .width('100%')
        .layoutWeight(1)
      } else if (this.shell.discussionSubTab === 'articles') {
        Column() {
          CollectionsListView({
            store: this.shell.newsStore,
            isDark: this.isDark,
            resolveMediaUrl: (rawSrc: string) => this.resolveSafeMedia(rawSrc),
            onOpenCollection: (collectionId: string) => {
              this.shell.newsStore.openCollection(collectionId);
            }
          })
        }
        .width('100%')
        .layoutWeight(1)
      } else {
        Column() {
          NewsArticlesListView({
            store: this.shell.newsStore,
            isDark: this.isDark,
            resolveMediaUrl: (rawSrc: string) => this.resolveSafeMedia(rawSrc),
            onOpenArticle: (articleId: string) => {
              this.shell.newsStore.openArticle(articleId, false);
            }
          })
        }
        .width('100%')
        .layoutWeight(1)
      }
    }
    .width('100%')
    .height('100%')
  }

  @Builder
  DiscussionTabPill(sub: DiscussionSubTab, label: string) {
    Column({ space: 5 }) {
      Text(label)
        .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
        .fontSize(20)
        .fontColor(this.shell.discussionSubTab === sub ? this.palette.seal : this.palette.inkSecond)
      Row()
        .width(this.shell.discussionSubTab === sub ? 22 : 0)
        .height(HARMONY_SPACING.tabIndicatorWidthVp)
        .borderRadius(2)
        .backgroundColor(this.palette.seal)
        .animation({ duration: 250, curve: Curve.FastOutSlowIn })
    }
    .onClick(() => {
      ArtVennHaptics.trigger('selection_tick');
      this.shell.selectDiscussionSubTab(sub);
    })
  }

  @Builder
  TimelineSurface() {
    TimelineScreen({
      store: this.shell.timelineStore,
      isDark: this.isDark,
      resolveMediaUrl: (rawSrc: string) => this.resolveSafeMedia(rawSrc),
      onOpenCatalog: (catalogId: string, titleHint: string) => {
        this.shell.openCatalogWorkPage(catalogId, titleHint);
      },
      onOpenWork: (workId: string, titleHint: string) => {
        this.shell.openPublishedWorkPage(workId, titleHint);
      },
      onPostToTimelineEntry: (entryId: string, entryTitle: string) => {
        this.shell.openComposerForTimelineEntry(entryId, entryTitle);
      }
    })
  }

  @Builder
  MeSurface() {
    if (this.shell.activeAccount !== undefined && this.shell.activeAccount.status === 'active') {
      ProfileScreen({
        store: this.shell.ownProfileStore,
        isDark: this.isDark,
        resolveMediaUrl: (rawSrc: string) => this.resolveSafeMedia(rawSrc),
        onOpenSettings: () => {
          this.shell.openSettings();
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
        }
      })
    } else {
      Column() {
        Row() {
          Text('我')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(HARMONY_TYPOGRAPHY.pageTitleFp)
            .fontColor(this.palette.ink)
            .layoutWeight(1)
          Text('设置')
            .fontSize(14)
            .fontColor(this.palette.inkSecond)
            .padding({ left: 12, right: 12, top: 7, bottom: 7 })
            .borderRadius(HARMONY_RADII.capsuleVp)
            .backgroundColor(this.palette.slot)
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.shell.openSettings();
            })
        }
        .width('100%')
        .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 10, bottom: HARMONY_SPACING.underBarVp })

        Scroll() {
          Column({ space: 24 }) {
            Column({ space: 12 }) {
              Text(this.shell.activeAccount?.status === 'reauth_required' ? '需重新登录' : '登录由于艺')
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(22)
                .fontColor(this.palette.ink)
              Text(
                this.shell.activeAccount?.status === 'reauth_required'
                  ? `账户 ${this.shell.activeAccount.displayName} 的登录状态已失效，请重新验证登录。`
                  : '登录后同步个人书架、喜欢、关注，并可使用头像与主页背景编辑、多账户安全切换。'
              )
                .fontSize(13)
                .lineHeight(20)
                .fontColor(this.palette.inkSecond)

              Row({ space: 12 }) {
                Button('登录 / 注册')
                  .type(ButtonType.Capsule)
                  .backgroundColor(this.palette.seal)
                  .fontColor(this.palette.onSeal)
                  .height(42)
                  .layoutWeight(1)
                  .onClick(() => {
                    ArtVennHaptics.trigger('selection_tick');
                    this.shell.openAuthFlow();
                  })

                if (this.shell.heldAccountCount > 0) {
                  Button(`切换账户 (${this.shell.heldAccountCount})`)
                    .type(ButtonType.Capsule)
                    .backgroundColor(this.palette.slot)
                    .fontColor(this.palette.ink)
                    .height(42)
                    .onClick(() => {
                      this.shell.openAccountSecurity();
                    })
                }
              }
              .width('100%')
            }
            .width('100%')
            .alignItems(HorizontalAlign.Start)
            .padding(16)
            .backgroundColor(this.palette.grouped)
            .border({ width: 0.6, color: this.palette.borderRule })

            Column({ space: 10 }) {
              Text(`本机收藏（${this.shell.guestFavoriteKeys.length}）`)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(18)
                .fontColor(this.palette.ink)
                .width('100%')
              Text('收藏保存在此设备；登录后可合并到账户。清除应用数据可能移除本机收藏。')
                .fontSize(12)
                .lineHeight(18)
                .fontColor(this.palette.inkThird)
                .width('100%')

              if (this.shell.guestFavoriteKeys.length === 0) {
                Text('在作品页点按「收藏」即可保存至本机书架。')
                  .fontSize(13)
                  .fontColor(this.palette.inkThird)
                  .padding({ top: 12, bottom: 12 })
              } else {
                ForEach(this.shell.guestFavoriteKeys, (key: string) => {
                  Row() {
                    Text(key.startsWith('catalog:') ? key.slice('catalog:'.length) : key)
                      .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                      .fontSize(15)
                      .fontColor(this.palette.ink)
                      .layoutWeight(1)
                    Text('展阅 →').fontSize(13).fontColor(this.palette.seal)
                  }
                  .width('100%')
                  .padding({ top: 12, bottom: 12 })
                  .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
                  .onClick(() => {
                    if (key.startsWith('catalog:')) {
                      this.shell.openCatalogWorkPage(key.slice('catalog:'.length));
                    } else if (key.startsWith('work:')) {
                      this.shell.openPublishedWorkPage(key.slice('work:'.length));
                    }
                  })
                }, (key: string) => `fav_${key}`)
              }
            }
            .width('100%')
            .alignItems(HorizontalAlign.Start)
          }
          .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, bottom: 36 })
        }
        .layoutWeight(1)
        .width('100%')
      }
      .width('100%')
      .height('100%')
    }
  }

  @Builder
  ActiveTabContent() {
    if (this.shell.activeTab === 'discover') {
      DiscoverScreen({
        store: this.shell.discoverStore,
        feedLayout: this.shell.feedLayout,
        backendOrigin: this.shell.config.backendOrigin,
        allowLoopbackHttp: this.shell.config.allowLoopbackHttp,
        isDark: this.isDark,
        stageWidthVp: Math.min(
          HARMONY_SPACING.readingContainerMaxVp,
          Math.max(280, this.metrics.widthVp - (this.metrics.layoutMode === 'split-pane' ? 120 : 32))
        ),
        onOpenItem: (item: DiscoverItem, openColophon: boolean) => {
          this.shell.openDiscoverItem(item, openColophon);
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
        onOpenSettings: () => {
          this.shell.openSettings();
        },
        onOpenPrivacy: () => {
          this.openExternalPolicy('/policies/privacy');
        },
        onOpenComposer: () => {
          this.shell.openComposerNew();
        }
      })
    } else if (this.shell.activeTab === 'catalog') {
      CatalogScreen({
        store: this.shell.catalogStore,
        backendOrigin: this.shell.config.backendOrigin,
        allowLoopbackHttp: this.shell.config.allowLoopbackHttp,
        isDark: this.isDark,
        viewportWidthVp: this.metrics.layoutMode === 'split-pane'
          ? Math.max(360, this.metrics.widthVp - 120)
          : this.metrics.widthVp,
        onOpenCatalog: (catalogId: string, titleHint: string) => {
          this.shell.openCatalogWorkPage(catalogId, titleHint);
        }
      })
    } else if (this.shell.activeTab === 'news') {
      this.DiscussionInterimSurface()
    } else if (this.shell.activeTab === 'timeline') {
      this.TimelineSurface()
    } else {
      this.MeSurface()
    }
  }

  @Builder
  FixedBottomTabBar() {
    Row() {
      ForEach(PRIMARY_TABS, (tab: TabNavItem) => {
        Column({ space: 3 }) {
          Text(tab.glyph)
            .fontSize(17)
            .fontColor(this.shell.activeTab === tab.id ? this.palette.seal : this.palette.inkThird)
          Text(tab.label)
            .fontFamily(ArtVennFontRegistry.resolveFamily('interface'))
            .fontSize(11)
            .fontWeight(this.shell.activeTab === tab.id ? FontWeight.Medium : FontWeight.Normal)
            .fontColor(this.shell.activeTab === tab.id ? this.palette.seal : this.palette.inkSecond)
        }
        .id(`tab_${tab.id}`)
        .layoutWeight(1)
        .height(54)
        .justifyContent(FlexAlign.Center)
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.shell.selectTab(tab.id);
        })
      }, (tab: TabNavItem) => tab.id)
    }
    .width('100%')
    .padding({ top: 4, bottom: 8 })
    .backgroundColor(resolveGlassSurface('regular', {
      isDark: this.isDark,
      highContrastEnabled: false,
      reducedTransparency: false,
      lowRamDevice: false,
      glassBlurAllowed: true
    }).backgroundColor)
    .border({ width: { top: 0.5 }, color: this.palette.borderRule })
  }

  @Builder
  SideNavRail() {
    Column({ space: 8 }) {
      Text('由于艺')
        .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
        .fontSize(this.metrics.widthClass === 'wide' ? 20 : 15)
        .fontColor(this.palette.ink)
        .padding({ top: 18, bottom: 16 })

      ForEach(PRIMARY_TABS, (tab: TabNavItem) => {
        Row({ space: 10 }) {
          Text(tab.glyph)
            .fontSize(17)
            .fontColor(this.shell.activeTab === tab.id ? this.palette.seal : this.palette.inkThird)
          if (this.metrics.widthClass === 'wide') {
            Text(tab.label)
              .fontFamily(ArtVennFontRegistry.resolveFamily('interface'))
              .fontSize(14)
              .fontWeight(this.shell.activeTab === tab.id ? FontWeight.Medium : FontWeight.Normal)
              .fontColor(this.shell.activeTab === tab.id ? this.palette.seal : this.palette.inkSecond)
          }
        }
        .id(`rail_${tab.id}`)
        .width('100%')
        .height(48)
        .justifyContent(this.metrics.widthClass === 'wide' ? FlexAlign.Start : FlexAlign.Center)
        .padding({ left: this.metrics.widthClass === 'wide' ? 16 : 0 })
        .borderRadius(HARMONY_RADII.filterCellVp)
        .backgroundColor(this.shell.activeTab === tab.id ? this.palette.sealWash : Color.Transparent)
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.shell.selectTab(tab.id);
        })
      }, (tab: TabNavItem) => `rail_${tab.id}`)
    }
    .width(this.metrics.widthClass === 'wide' ? 168 : 76)
    .height('100%')
    .padding({ left: 10, right: 10 })
    .backgroundColor(this.palette.grouped)
    .border({ width: { right: 0.5 }, color: this.palette.borderRule })
  }

  @Builder
  PrivacyToggleRow(label: string, field: 'favorites' | 'likes' | 'followers' | 'following', current: PrivacyVisibility) {
    Row() {
      Text(label).fontSize(14).fontColor(this.palette.ink).layoutWeight(1)
      Text(current === 'public' ? '公开' : '仅自己可见')
        .fontSize(12)
        .fontColor(current === 'public' ? this.palette.inkSecond : this.palette.seal)
        .padding({ left: 10, right: 10, top: 5, bottom: 5 })
        .borderRadius(HARMONY_RADII.capsuleVp)
        .backgroundColor(current === 'public' ? this.palette.slot : this.palette.sealWash)
        .onClick(() => {
          ArtVennHaptics.trigger('toggle_on');
          this.shell.ownProfileStore.updatePrivacyField(field, current === 'public' ? 'private' : 'public');
        })
    }
    .width('100%')
    .padding({ top: 6, bottom: 6 })
  }

  @Builder
  SettingsSheetContent() {
    Scroll() {
      Column({ space: 22 }) {
        // Group 1: Account & Security (HM07 / HM10)
        Column({ space: 10 }) {
          Text('账号与安全').fontSize(13).fontColor(this.palette.inkThird).width('100%')
          if (this.shell.activeAccount !== undefined) {
            Row() {
              Column({ space: 2 }) {
                Text(this.shell.activeAccount.displayName)
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(17)
                  .fontColor(this.palette.ink)
                Text(`@${this.shell.activeAccount.handle} · 本机 ${this.shell.heldAccountCount} / 3 账户`)
                  .fontSize(12)
                  .fontColor(this.palette.inkThird)
              }
              .alignItems(HorizontalAlign.Start)
              .layoutWeight(1)

              Text('管理与切换 →')
                .fontSize(13)
                .fontColor(this.palette.seal)
                .onClick(() => {
                  this.shell.openAccountSecurity();
                })
            }
            .width('100%')
            .padding({ top: 6, bottom: 6 })
          } else {
            Button('登录或注册由于艺账号')
              .type(ButtonType.Capsule)
              .backgroundColor(this.palette.seal)
              .fontColor(this.palette.onSeal)
              .width('100%')
              .height(42)
              .onClick(() => {
                this.shell.settingsSheetOpen = false;
                this.shell.openAuthFlow();
              })
          }
        }
        .width('100%')
        .padding({ bottom: 10 })
        .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })

        // Group 2: Profile & Privacy (when signed in)
        if (this.shell.activeAccount !== undefined && this.shell.activeAccount.status === 'active') {
          Column({ space: 8 }) {
            Text('个人资料与隐私').fontSize(13).fontColor(this.palette.inkThird).width('100%')
            Row({ space: 10 }) {
              Button('编辑资料')
                .type(ButtonType.Capsule)
                .backgroundColor(this.palette.slot)
                .fontColor(this.palette.ink)
                .fontSize(12)
                .height(34)
                .onClick(() => {
                  this.shell.settingsSheetOpen = false;
                  this.shell.ownProfileStore.editSheetOpen = true;
                })
              Button('更换头像')
                .type(ButtonType.Capsule)
                .backgroundColor(this.palette.slot)
                .fontColor(this.palette.ink)
                .fontSize(12)
                .height(34)
                .onClick(() => {
                  this.shell.settingsSheetOpen = false;
                  this.shell.avatarEditorOpen = true;
                })
              Button('更换封面')
                .type(ButtonType.Capsule)
                .backgroundColor(this.palette.slot)
                .fontColor(this.palette.ink)
                .fontSize(12)
                .height(34)
                .onClick(() => {
                  this.shell.settingsSheetOpen = false;
                  this.shell.coverEditorOpen = true;
                })
            }
            .width('100%')

            if (this.shell.ownProfileStore.profile !== undefined) {
              this.PrivacyToggleRow('收藏列表可见性', 'favorites', this.shell.ownProfileStore.profile.privacy.favorites)
              this.PrivacyToggleRow('喜欢列表可见性', 'likes', this.shell.ownProfileStore.profile.privacy.likes)
              this.PrivacyToggleRow('关注列表可见性', 'following', this.shell.ownProfileStore.profile.privacy.following)
              this.PrivacyToggleRow('粉丝列表可见性', 'followers', this.shell.ownProfileStore.profile.privacy.followers)
            }

            Row() {
              Text('已屏蔽账户').fontSize(14).fontColor(this.palette.ink).layoutWeight(1)
              Text('查看 →').fontSize(12).fontColor(this.palette.inkThird)
            }
            .width('100%')
            .padding({ top: 8, bottom: 8 })
            .onClick(() => {
              this.shell.settingsSheetOpen = false;
              this.shell.ownProfileStore.openRelationshipList('blocks');
            })
          }
          .width('100%')
          .padding({ bottom: 10 })
          .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
        }

        // Group 3: Appearance & Layout
        Column({ space: 10 }) {
          Text('外观与排布').fontSize(13).fontColor(this.palette.inkThird).width('100%')
          Row({ space: 10 }) {
            this.ThemeChoice('light', '浅色')
            this.ThemeChoice('dark', '深色')
            this.ThemeChoice('system', '跟随系统')
          }
          .width('100%')
          Text('立即生效，保存在当前设备。').fontSize(12).fontColor(this.palette.inkThird).width('100%')
          Row({ space: 10 }) {
            this.LayoutChoice('calligraphy', '书法模式（单列横卷）')
            this.LayoutChoice('normal', '正常模式（双列）')
          }
          .width('100%')
        }
        .width('100%')

        // Group 4: Recommendation & Interests
        Column({ space: 10 }) {
          Row() {
            Column({ space: 3 }) {
              Text('个性化发现推荐').fontSize(15).fontColor(this.palette.ink)
              Text('关闭后按基础公共流展示，且不再发送偏好。').fontSize(12).fontColor(this.palette.inkThird)
            }
            .alignItems(HorizontalAlign.Start)
            .layoutWeight(1)

            Toggle({ type: ToggleType.Switch, isOn: !this.shell.personalizationOff })
              .selectedColor(this.palette.seal)
              .onChange((isOn: boolean) => {
                ArtVennHaptics.trigger('toggle_on');
                this.shell.setPersonalizationOff(!isOn);
              })
          }
          .width('100%')

          Row() {
            Text('已选偏好仅保存在当前设备（最多 12 项）').fontSize(12).fontColor(this.palette.inkThird).layoutWeight(1)
            Text('清除偏好')
              .fontSize(12)
              .fontColor(this.palette.seal)
              .padding({ left: 10, right: 10, top: 5, bottom: 5 })
              .borderRadius(HARMONY_RADII.capsuleVp)
              .backgroundColor(this.palette.sealWash)
              .onClick(() => {
                ArtVennHaptics.trigger('selection_tick');
                this.shell.clearDiscoverInterests();
              })
          }
          .width('100%')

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
                  .fontSize(12)
                  .fontColor(this.isSettingsInterestSelected(opt) ? this.palette.seal : this.palette.inkSecond)
                  .padding({ left: 10, right: 10, top: 6, bottom: 6 })
                  .margin({ right: 8, bottom: 8 })
                  .borderRadius(HARMONY_RADII.filterCellVp)
                  .backgroundColor(this.isSettingsInterestSelected(opt) ? this.palette.sealWash : this.palette.grouped)
                  .border({
                    width: 0.7,
                    color: this.isSettingsInterestSelected(opt) ? this.palette.seal : this.palette.borderRule
                  })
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
              Text('重试')
                .fontSize(12)
                .fontColor(this.palette.seal)
                .padding({ left: 10, right: 10, top: 5, bottom: 5 })
                .borderRadius(HARMONY_RADII.capsuleVp)
                .backgroundColor(this.palette.sealWash)
                .onClick(() => {
                  ArtVennHaptics.trigger('selection_tick');
                  this.shell.discoverStore.ensureInterestOptionsLoaded(true);
                })
            }
            .width('100%')
          }
        }
        .width('100%')
        .padding({ top: 10, bottom: 10 })
        .border({ width: { top: 0.5, bottom: 0.5 }, color: this.palette.borderRule })

        // Group 5: Community Inbox, Moderation, Feedback, Policy & Account Deletion
        Column({ space: 10 }) {
          Text('创作、协作与消息').fontSize(13).fontColor(this.palette.inkThird).width('100%')
          if (this.shell.isSignedIn()) {
            Row() {
              Text('专题创作与草稿').fontSize(15).fontColor(this.palette.ink).layoutWeight(1)
              Text('→').fontSize(14).fontColor(this.palette.inkThird)
            }
            .width('100%')
            .padding({ top: 10, bottom: 10 })
            .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
            .onClick(() => {
              this.shell.openArticleEditor();
            })

            Row() {
              Text('AI 协作授权管理').fontSize(15).fontColor(this.palette.ink).layoutWeight(1)
              Text('→').fontSize(14).fontColor(this.palette.inkThird)
            }
            .width('100%')
            .padding({ top: 10, bottom: 10 })
            .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
            .onClick(() => {
              this.shell.openAgentOAuthConnections();
            })
          }
          Row() {
            Text('消息中心（通知与私信）').fontSize(15).fontColor(this.palette.ink).layoutWeight(1)
            Text('→').fontSize(14).fontColor(this.palette.inkThird)
          }
          .width('100%')
          .padding({ top: 10, bottom: 10 })
          .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
          .onClick(() => {
            this.shell.openMessagesHub();
          })

          Row() {
            Text('我的举报与申诉').fontSize(15).fontColor(this.palette.ink).layoutWeight(1)
            Text('→').fontSize(14).fontColor(this.palette.inkThird)
          }
          .width('100%')
          .padding({ top: 10, bottom: 10 })
          .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
          .onClick(() => {
            this.shell.openModerationCenter();
          })

          Row() {
            Text('意见反馈').fontSize(15).fontColor(this.palette.ink).layoutWeight(1)
            Text('→').fontSize(14).fontColor(this.palette.inkThird)
          }
          .width('100%')
          .padding({ top: 10, bottom: 10 })
          .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
          .onClick(() => {
            this.shell.openFeedbackSheet();
          })

          if (this.shell.isSignedIn()) {
            Row() {
              Text('注销当前账号').fontSize(15).fontColor(this.palette.seal).layoutWeight(1)
              Text('→').fontSize(14).fontColor(this.palette.seal)
            }
            .width('100%')
            .padding({ top: 10, bottom: 10 })
            .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
            .onClick(() => {
              this.shell.openAccountDeletion();
            })
          }

          this.PolicyRow('服务条款', '/policies/terms')
          this.PolicyRow('隐私政策', '/policies/privacy')
          this.PolicyRow('社区规则', '/policies/community')
          this.PolicyRow('举报、投诉与申诉', '/policies/reporting')
        }
        .width('100%')

        if (isQaEnabledForEnvironment(this.shell.config.environment)) {
          Column({ space: 10 }) {
            Text('由于艺 QA（仅开发态）')
              .fontSize(13)
              .fontWeight(FontWeight.Medium)
              .fontColor(this.palette.seal)
              .width('100%')
            Flex({ wrap: FlexWrap.Wrap }) {
              ForEach(QA_SCENARIO_OPTIONS.slice(), (opt: QaScenarioOption) => {
                Text(opt.label)
                  .fontSize(12)
                  .fontColor(this.shell.qaScenario === opt.id ? this.palette.onSeal : this.palette.inkSecond)
                  .padding({ left: 10, right: 10, top: 6, bottom: 6 })
                  .margin({ right: 8, bottom: 8 })
                  .borderRadius(HARMONY_RADII.filterCellVp)
                  .backgroundColor(this.shell.qaScenario === opt.id ? this.palette.seal : this.palette.slot)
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
          .padding({ top: 10 })
        }
      }
      .padding({ left: 18, right: 18, top: 10, bottom: 36 })
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }

  @Builder
  ThemeChoice(mode: ThemePreference, label: string) {
    Text(label)
      .fontSize(14)
      .fontColor(this.shell.themePreference === mode ? this.palette.seal : this.palette.inkSecond)
      .textAlign(TextAlign.Center)
      .layoutWeight(1)
      .padding({ top: 10, bottom: 10 })
      .borderRadius(HARMONY_RADII.filterCellVp)
      .backgroundColor(this.shell.themePreference === mode ? this.palette.sealWash : this.palette.grouped)
      .border({
        width: 0.7,
        color: this.shell.themePreference === mode ? this.palette.seal : this.palette.borderRule
      })
      .onClick(() => {
        ArtVennHaptics.trigger('selection_tick');
        this.shell.setTheme(mode);
      })
  }

  @Builder
  LayoutChoice(mode: FeedLayoutPreference, label: string) {
    Text(label)
      .fontSize(13)
      .fontColor(this.shell.feedLayout === mode ? this.palette.seal : this.palette.inkSecond)
      .textAlign(TextAlign.Center)
      .layoutWeight(1)
      .padding({ top: 10, bottom: 10, left: 6, right: 6 })
      .borderRadius(HARMONY_RADII.filterCellVp)
      .backgroundColor(this.shell.feedLayout === mode ? this.palette.sealWash : this.palette.grouped)
      .border({
        width: 0.7,
        color: this.shell.feedLayout === mode ? this.palette.seal : this.palette.borderRule
      })
      .onClick(() => {
        ArtVennHaptics.trigger('selection_tick');
        this.shell.setFeedLayout(mode);
      })
  }

  @Builder
  PolicyRow(label: string, path: string) {
    Row() {
      Text(label).fontSize(15).fontColor(this.palette.ink).layoutWeight(1)
      Text('↗').fontSize(14).fontColor(this.palette.inkThird)
    }
    .width('100%')
    .padding({ top: 12, bottom: 12 })
    .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
    .onClick(() => {
      this.openExternalPolicy(path);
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
      isDark: this.isDark,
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
      isDark: this.isDark,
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

  build() {
    Stack({ alignContent: Alignment.Center }) {
      this.PaperBackdrop()

      if (this.shell.articleEditorOpen) {
        ArticleEditorScreen({
          store: this.shell.articleAuthoringStore,
          authorDisplayName: this.shell.activeAccount?.displayName ?? '作者',
          isDark: this.isDark,
          resolveMediaUrl: (rawSrc: string) => this.resolveSafeMedia(rawSrc),
          onClose: () => {
            this.shell.closeArticleEditor();
          }
        })
      } else if (this.shell.composerOpen) {
        ComposerScreen({
          store: this.shell.composerStore,
          authorDisplayName: this.shell.activeAccount?.displayName ?? '书友',
          authorStudioName: this.shell.activeAccount?.studioName ?? '',
          isDark: this.isDark,
          resolveMediaUrl: (rawSrc: string) => this.resolveSafeMedia(rawSrc),
          onPickPhotos: () => {
            this.pickPhotosForComposer();
          },
          onClose: () => {
            this.shell.closeComposer();
          },
          onPublished: (workId: string) => {
            this.shell.closeComposer();
            this.shell.refreshOwnProfile();
            this.shell.openPublishedWorkPage(workId);
          }
        })
      } else if (this.shell.newsStore.articleReaderOpen) {
        ArticleReaderScreen({
          store: this.shell.newsStore,
          colophonStore: this.shell.colophonStore,
          isCalligraphyMode: this.shell.feedLayout === 'calligraphy',
          isSignedIn: this.shell.isSignedIn(),
          isDark: this.isDark,
          resolveMediaUrl: (rawSrc: string) => this.resolveSafeMedia(rawSrc),
          onBack: () => {
            this.shell.newsStore.closeArticleReader();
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
      } else if (this.shell.newsStore.collectionDetailOpen) {
        CollectionDetailScreen({
          store: this.shell.newsStore,
          isDark: this.isDark,
          resolveMediaUrl: (rawSrc: string) => this.resolveSafeMedia(rawSrc),
          onBack: () => {
            this.shell.newsStore.closeCollectionDetail();
          },
          onOpenArticle: (articleId: string) => {
            this.shell.newsStore.openArticle(articleId, false);
          },
          onOpenCatalog: (catalogId: string, titleHint: string) => {
            this.shell.newsStore.closeCollectionDetail();
            this.shell.openCatalogWorkPage(catalogId, titleHint);
          }
        })
      } else if (this.shell.workPageOpen) {
        WorkPageScreen({
          store: this.shell.workPageStore,
          colophonStore: this.shell.colophonStore,
          isCalligraphyMode: this.shell.feedLayout === 'calligraphy',
          isSignedIn: this.shell.isSignedIn(),
          isDark: this.isDark,
          isHalfFolded: this.shell.isHalfFolded(),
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
      } else if (this.shell.viewingAuthorProfileId.length > 0) {
        ProfileScreen({
          store: this.shell.viewedAuthorProfileStore,
          isDark: this.isDark,
          resolveMediaUrl: (rawSrc: string) => this.resolveSafeMedia(rawSrc),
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
          }
        })
      } else if (this.metrics.layoutMode === 'split-pane') {
        Row() {
          this.SideNavRail()
          Column() {
            this.StatusBannerRow()
            this.ActiveTabContent()
          }
          .layoutWeight(1)
          .height('100%')
        }
        .width('100%')
        .height('100%')
      } else {
        Column() {
          this.StatusBannerRow()
          Column() {
            this.ActiveTabContent()
          }
          .width('100%')
          .layoutWeight(1)

          this.FixedBottomTabBar()
        }
        .width('100%')
        .height('100%')
      }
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
      this.shell.onPostFirstFrameAppear();
    })
    .onAreaChange((_oldArea: Area, newArea: Area) => {
      const nextW = sanitizeDimensionVp(Number(newArea.width));
      const nextH = sanitizeDimensionVp(Number(newArea.height));
      if (Math.abs(nextW - this.containerWidthVp) >= 1 || Math.abs(nextH - this.containerHeightVp) >= 1) {
        this.containerWidthVp = nextW;
        this.containerHeightVp = nextH;
      }
    })
    .bindSheet(this.shell.settingsSheetOpen, this.SettingsSheetContent(), {
      detents: [SheetSize.MEDIUM, SheetSize.LARGE],
      title: { title: '设置' },
      backgroundColor: this.palette.paper,
      dragBar: true,
      onDisappear: () => {
        this.shell.settingsSheetOpen = false;
      }
    })
    .bindSheet(this.shell.authSheetOpen, this.AuthSheetBuilder(), {
      detents: [SheetSize.MEDIUM, SheetSize.LARGE],
      title: { title: '登录与注册' },
      backgroundColor: this.palette.paper,
      dragBar: true,
      onDisappear: () => {
        this.shell.authSheetOpen = false;
      }
    })
    .bindSheet(this.shell.accountSecuritySheetOpen, this.AccountSecuritySheetBuilder(), {
      detents: [SheetSize.MEDIUM, SheetSize.LARGE],
      title: { title: '账户与安全' },
      backgroundColor: this.palette.paper,
      dragBar: true,
      onDisappear: () => {
        this.shell.accountSecuritySheetOpen = false;
        this.shell.syncAccountHeaderState();
      }
    })
    .bindSheet(this.shell.avatarEditorOpen, this.AvatarEditorSheetBuilder(), {
      detents: [SheetSize.LARGE],
      title: { title: '编辑头像' },
      backgroundColor: this.palette.paper,
      dragBar: true,
      onDisappear: () => {
        this.shell.avatarEditorOpen = false;
      }
    })
    .bindSheet(this.shell.coverEditorOpen, this.CoverEditorSheetBuilder(), {
      detents: [SheetSize.LARGE],
      title: { title: '编辑主页背景' },
      backgroundColor: this.palette.paper,
      dragBar: true,
      onDisappear: () => {
        this.shell.coverEditorOpen = false;
      }
    })
    .bindSheet(this.shell.messagesSheetOpen, this.MessagesSheetBuilder(), {
      detents: [SheetSize.LARGE],
      title: { title: '消息中心' },
      backgroundColor: this.palette.paper,
      dragBar: true,
      onDisappear: () => {
        this.shell.messagesSheetOpen = false;
      }
    })
    .bindSheet(this.shell.feedbackSheetOpen, this.FeedbackSheetBuilder(), {
      detents: [SheetSize.MEDIUM, SheetSize.LARGE],
      title: { title: '意见反馈' },
      backgroundColor: this.palette.paper,
      dragBar: true,
      onDisappear: () => {
        this.shell.feedbackSheetOpen = false;
      }
    })
    .bindSheet(this.shell.moderationSheetOpen, this.ModerationSheetBuilder(), {
      detents: [SheetSize.LARGE],
      title: { title: '我的举报与申诉' },
      backgroundColor: this.palette.paper,
      dragBar: true,
      onDisappear: () => {
        this.shell.moderationSheetOpen = false;
      }
    })
    .bindSheet(this.shell.reportSheetOpen, this.ReportSheetBuilder(), {
      detents: [SheetSize.MEDIUM, SheetSize.LARGE],
      title: { title: '举报与投诉' },
      backgroundColor: this.palette.paper,
      dragBar: true,
      onDisappear: () => {
        this.shell.reportSheetOpen = false;
      }
    })
    .bindSheet(this.shell.appealSignInSheetOpen, this.AppealSignInSheetBuilder(), {
      detents: [SheetSize.MEDIUM, SheetSize.LARGE],
      title: { title: '受限账号申诉登录' },
      backgroundColor: this.palette.paper,
      dragBar: true,
      onDisappear: () => {
        this.shell.appealSignInSheetOpen = false;
      }
    })
    .bindSheet(this.shell.accountDeletionSheetOpen, this.AccountDeletionSheetBuilder(), {
      detents: [SheetSize.LARGE],
      title: { title: '注销账号' },
      backgroundColor: this.palette.paper,
      dragBar: true,
      onDisappear: () => {
        this.shell.accountDeletionSheetOpen = false;
      }
    })
    .bindSheet(this.shell.agentOAuthSheetOpen, this.AgentOAuthSheetBuilder(), {
      detents: [SheetSize.MEDIUM, SheetSize.LARGE],
      title: { title: 'AI 写作协作授权' },
      backgroundColor: this.palette.paper,
      dragBar: true,
      onDisappear: () => {
        this.shell.agentOAuthStore.closeEphemeralWeb();
        this.shell.agentOAuthSheetOpen = false;
      }
    })
  }
}
