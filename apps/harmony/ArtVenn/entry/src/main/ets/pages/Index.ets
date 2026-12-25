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
import { DiscoverInterestOption, DiscoverItem, InterestDimension, isSafeHttpUrl } from '@artvenn/core-model';
import { FeedLayoutPreference, ThemePreference } from '@artvenn/core-storage';
import {
  QA_SCENARIO_OPTIONS,
  QaScenarioOption,
  isQaEnabledForEnvironment
} from '@artvenn/feature-qa';
import { DiscoverScreen } from '@artvenn/feature-discover';
import { CatalogScreen } from '@artvenn/feature-catalog';
import { WorkPageScreen } from '@artvenn/feature-workpage';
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
    if (this.shell.settingsSheetOpen) {
      this.shell.settingsSheetOpen = false;
      return true;
    }
    if (this.shell.workPageOpen) {
      this.shell.closeWorkPage();
      return true;
    }
    if (this.shell.activeTab === 'catalog' && this.shell.catalogStore.searchOpen) {
      this.shell.catalogStore.closeSearch();
      return true;
    }
    return false;
  }

  private openExternalUrl(rawUrl: string): void {
    if (!isSafeHttpUrl(rawUrl, this.shell.config.allowLoopbackHttp)) {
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

  private handleShareCatalog(title: string, catalogId: string): void {
    const shareUrl = `${this.shell.config.webOrigin}/catalog/${encodeURIComponent(catalogId)}`;
    this.shell.workPageStore.inlineNotice = `已准备分享「${title}」（${shareUrl}）`;
  }

  @Builder
  PaperBackdrop() {
    // Pre-baked 384x512 opaque paper grain texture tile (HD11).
    Image(this.isDark ? $r('app.media.artvenn_paper_dark_tile') : $r('app.media.artvenn_paper_light_tile'))
      .width('100%')
      .height('100%')
      .objectRepeat(ImageRepeat.XY)
      .objectFit(ImageFit.None)
      .backgroundColor(this.palette.paper)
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
      }
      .width('100%')
      .padding({
        left: HARMONY_SPACING.sideMarginVp,
        right: HARMONY_SPACING.sideMarginVp,
        top: 14,
        bottom: 12
      })

      Column({ space: 10 }) {
        Text('尚未开放')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(22)
          .fontColor(this.palette.ink)
        Text('这部分内容将在后续版本中提供。')
          .fontSize(14)
          .fontColor(this.palette.inkSecond)
        Text(
          this.shell.discussionSubTab === 'threads'
            ? '话题热度榜、提出话题与参与话题将在 H3 开放。'
            : this.shell.discussionSubTab === 'articles'
              ? '原生 BlockNote v1 专题阅读与写作将在 H5 / H6 开放。'
              : '编辑部近闻阅读流将在 H5 开放。'
        )
          .fontSize(12)
          .fontColor(this.palette.inkThird)
          .textAlign(TextAlign.Center)
          .padding({ left: 32, right: 32 })
      }
      .width('100%')
      .layoutWeight(1)
      .justifyContent(FlexAlign.Center)
      .alignItems(HorizontalAlign.Center)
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
      this.shell.discussionSubTab = sub;
    })
  }

  @Builder
  TimelineInterimSurface() {
    Column() {
      Row() {
        Text('时间轴')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(HARMONY_TYPOGRAPHY.pageTitleFp)
          .fontColor(this.palette.ink)
      }
      .width('100%')
      .padding({
        left: HARMONY_SPACING.sideMarginVp,
        right: HARMONY_SPACING.sideMarginVp,
        top: 10,
        bottom: HARMONY_SPACING.underBarVp
      })

      Column({ space: 10 }) {
        Text('尚未开放')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(22)
          .fontColor(this.palette.ink)
        Text('这部分内容将在后续版本中提供。')
          .fontSize(14)
          .fontColor(this.palette.inkSecond)
        Text('22 独立朝代编年轴、新版纪年页与全屏 9° 装裱卡堆将在 H5 完整呈现。')
          .fontSize(12)
          .fontColor(this.palette.inkThird)
          .textAlign(TextAlign.Center)
          .padding({ left: 32, right: 32 })
      }
      .width('100%')
      .layoutWeight(1)
      .justifyContent(FlexAlign.Center)
      .alignItems(HorizontalAlign.Center)
    }
    .width('100%')
    .height('100%')
  }

  @Builder
  GuestProfileSurface() {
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
      .padding({
        left: HARMONY_SPACING.sideMarginVp,
        right: HARMONY_SPACING.sideMarginVp,
        top: 10,
        bottom: HARMONY_SPACING.underBarVp
      })

      Scroll() {
        Column({ space: 24 }) {
          Column({ space: 8 }) {
            Text('访客阅览')
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(20)
              .fontColor(this.palette.ink)
            Text('登录、三账号硬件加密切换、两屏纯净主页与头像/背景编辑器将在 H2 完整开放。')
              .fontSize(13)
              .lineHeight(20)
              .fontColor(this.palette.inkSecond)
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
                  Text('展阅 →')
                    .fontSize(13)
                    .fontColor(this.palette.seal)
                }
                .width('100%')
                .padding({ top: 12, bottom: 12 })
                .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
                .onClick(() => {
                  if (key.startsWith('catalog:')) {
                    this.shell.openCatalogWorkPage(key.slice('catalog:'.length));
                  }
                })
              }, (key: string) => `fav_${key}`)
            }
          }
          .width('100%')
          .alignItems(HorizontalAlign.Start)
        }
        .padding({
          left: HARMONY_SPACING.sideMarginVp,
          right: HARMONY_SPACING.sideMarginVp,
          bottom: 36
        })
      }
      .layoutWeight(1)
      .width('100%')
    }
    .width('100%')
    .height('100%')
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
        onToggleLayout: () => {
          this.shell.toggleFeedLayout();
        },
        onOpenSettings: () => {
          this.shell.openSettings();
        },
        onOpenPrivacy: () => {
          this.openExternalPolicy('/policies/privacy');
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
      this.TimelineInterimSurface()
    } else {
      this.GuestProfileSurface()
    }
  }

  @Builder
  FixedBottomTabBar() {
    // 5 fixed bottom tabs that NEVER minimize on scroll (HD2 / HM02).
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
  SettingsSheetContent() {
    Scroll() {
      Column({ space: 22 }) {
        // Appearance group
        Column({ space: 10 }) {
          Text('外观')
            .fontSize(13)
            .fontColor(this.palette.inkThird)
            .width('100%')
          Row({ space: 10 }) {
            this.ThemeChoice('light', '浅色')
            this.ThemeChoice('dark', '深色')
            this.ThemeChoice('system', '跟随系统')
          }
          .width('100%')
          Text('立即生效，保存在当前设备。')
            .fontSize(12)
            .fontColor(this.palette.inkThird)
            .width('100%')
        }
        .width('100%')

        // Layout group
        Column({ space: 10 }) {
          Text('发现排布')
            .fontSize(13)
            .fontColor(this.palette.inkThird)
            .width('100%')
          Row({ space: 10 }) {
            this.LayoutChoice('calligraphy', '书法模式（单列横卷）')
            this.LayoutChoice('normal', '正常模式（双列）')
          }
          .width('100%')
        }
        .width('100%')

        // Recommendation group
        Column({ space: 10 }) {
          Row() {
            Column({ space: 3 }) {
              Text('个性化发现推荐')
                .fontSize(15)
                .fontColor(this.palette.ink)
              Text('关闭后按基础公共流展示，且不再发送偏好。')
                .fontSize(12)
                .fontColor(this.palette.inkThird)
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
            Text('已选偏好仅保存在当前设备（最多 12 项）')
              .fontSize(12)
              .fontColor(this.palette.inkThird)
              .layoutWeight(1)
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
              Text('正在读取推荐偏好项…')
                .fontSize(12)
                .fontColor(this.palette.inkThird)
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

        // Policy & rules (HD12 canonical hosted Web `/policies/*` routes)
        Column({ space: 10 }) {
          Text('帮助与规则')
            .fontSize(13)
            .fontColor(this.palette.inkThird)
            .width('100%')
          this.PolicyRow('服务条款', '/policies/terms')
          this.PolicyRow('隐私政策', '/policies/privacy')
          this.PolicyRow('社区规则', '/policies/community')
          this.PolicyRow('举报、投诉与申诉', '/policies/reporting')
        }
        .width('100%')

        // Development-only QA launcher (Constitution §4 / HM15: strictly excluded in Production)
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
      .padding({ left: 18, right: 18, top: 18, bottom: 36 })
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
      Text(label)
        .fontSize(15)
        .fontColor(this.palette.ink)
        .layoutWeight(1)
      Text('↗')
        .fontSize(14)
        .fontColor(this.palette.inkThird)
    }
    .width('100%')
    .padding({ top: 12, bottom: 12 })
    .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
    .onClick(() => {
      this.openExternalPolicy(path);
    })
  }

  build() {
    Stack({ alignContent: Alignment.Center }) {
      this.PaperBackdrop()

      if (this.shell.workPageOpen) {
        WorkPageScreen({
          store: this.shell.workPageStore,
          isDark: this.isDark,
          isHalfFolded: this.shell.isHalfFolded(),
          onBack: () => {
            this.shell.closeWorkPage();
          },
          onShare: (title: string, catalogId: string) => {
            this.handleShareCatalog(title, catalogId);
          },
          onOpenUrl: (url: string) => {
            this.openExternalUrl(url);
          }
        })
      } else if (this.metrics.layoutMode === 'split-pane') {
        Row() {
          this.SideNavRail()
          Column() {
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
            this.ActiveTabContent()
          }
          .layoutWeight(1)
          .height('100%')
        }
        .width('100%')
        .height('100%')
      } else {
        Column() {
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
      // HP5: trigger network refresh strictly after first frame mounts.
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
  }
}
