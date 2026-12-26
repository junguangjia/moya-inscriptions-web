import { SymbolGlyphModifier } from '@kit.ArkUI';
import {
  HdsNavigation,
  HdsNavigationTitleMode
} from '@kit.UIDesignKit';
import {
  ArtVennArtworkPlate,
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HARMONY_TYPOGRAPHY,
  HDS_CARD_RADIUS_VP,
  HDS_FLOATING_TAB_CLEARANCE_VP,
  HDS_HEADER_CLEARANCE_VP,
  HDS_INNER_RADIUS_VP,
  HarmonyPalette,
  HdsEmptyStateView,
  buildHdsTitleBarStyle,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import {
  CatalogMediaItem,
  DiscoverInterestOption,
  DiscoverItem,
  InterestDimension
} from '@artvenn/core-model';
import {
  clampDiscoverStageAspectRatio,
  pickRenditionForSlot
} from '@artvenn/core-media';
import { FeedLayoutPreference } from '@artvenn/core-storage';
import { DiscoverFeedStore, INTEREST_CARD_AFTER_INDEX } from '../state/DiscoverFeedStore';

/**
 * Pure HarmonyOS 6 HDS Discover Feed (HM04):
 * - Official `HdsNavigation` with `HdsNavigationTitleMode.FREE` collapsing header,
 *   `ScrollEffectType.IMMERSIVE_GRADIENT_BLUR`, `bindToScrollable`, and circular
 *   `SymbolGlyphModifier` toolbar buttons (Layout toggle, Compose, Settings).
 * - Elevated 20 vp Xuan-paper gallery cards on warm textured ground, RTL Swiper
 *   rolls with trailing colophon preview, museum-grade `ArtVennArtworkPlate`
 *   fallback for Debug QA plates / no-media entries, `EdgeEffect.Spring`, and
 *   floating `HdsTabs` overlap clearance so content glides beneath the frosted bar.
 */
@ComponentV2
export struct DiscoverScreen {
  @Param @Require store: DiscoverFeedStore;
  @Param @Require feedLayout: FeedLayoutPreference;
  @Param @Require backendOrigin: string;
  @Param allowLoopbackHttp: boolean = true;
  @Param isDark: boolean = false;
  @Param highContrast: boolean = false;
  @Param reduceMotion: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param stageWidthVp: number = 358;
  @Param initialScrollIndex: number = 0;
  @Param onScrollIndexChanged: (index: number) => void = () => {};
  @Param onOpenItem: (item: DiscoverItem, openColophon: boolean) => void = () => {};
  @Param onOpenAuthor: (authorId: string) => void = () => {};
  @Param onQuickFavorite: (item: DiscoverItem) => void = () => {};
  @Param onQuickShare: (item: DiscoverItem) => void = () => {};
  @Param onToggleLayout: () => void = () => {};
  @Param onOpenSettings: () => void = () => {};
  @Param onOpenPrivacy: () => void = () => {};
  @Param onOpenComposer: () => void = () => {};
  @Param onEnableQaShowcase: (() => void) | undefined = undefined;

  private readonly tabNavStack: NavPathStack = new NavPathStack();
  private readonly listScroller: Scroller = new Scroller();
  private readonly normalScroller: Scroller = new Scroller();
  private restoredScrollOnce: boolean = false;

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  private resolveImageSrc(media: CatalogMediaItem | undefined, targetWidthPx: number): string {
    if (media === undefined || media.src.length === 0) {
      return '';
    }
    const picked = pickRenditionForSlot(
      media,
      targetWidthPx,
      'feed_stage',
      false,
      this.backendOrigin,
      this.allowLoopbackHttp
    );
    return picked !== null ? picked.resolvedUrl : '';
  }

  private gallerySlides(item: DiscoverItem): CatalogMediaItem[] {
    if (item.gallery.length > 0) {
      return item.gallery.slice();
    }
    if (item.media !== undefined) {
      return [item.media];
    }
    return [];
  }

  private stageHeightForItem(item: DiscoverItem): number {
    const slides = this.gallerySlides(item);
    const first = slides.length > 0 ? slides[0] : undefined;
    const ratio = first !== undefined
      ? clampDiscoverStageAspectRatio(first.width, first.height)
      : 1.0;
    const width = Math.max(240, Math.min(this.stageWidthVp - 24, 656));
    return Math.round(width * ratio);
  }

  private isInterestSelected(option: DiscoverInterestOption): boolean {
    const sel = this.store.selectedInterests;
    if (option.dimension === 'category') {
      return sel.category.indexOf(option.value) >= 0;
    }
    if (option.dimension === 'era') {
      return sel.era.indexOf(option.value) >= 0;
    }
    return sel.script.indexOf(option.value) >= 0;
  }

  @Builder
  ArtworkSlide(
    item: DiscoverItem,
    media: CatalogMediaItem,
    heightVp: number,
    province: string | undefined,
    isFirst: boolean
  ) {
    Stack({ alignContent: Alignment.TopEnd }) {
      if (this.resolveImageSrc(media, 960).length > 0) {
        Image(this.resolveImageSrc(media, 960))
          .width('100%')
          .height(heightVp)
          .objectFit(ImageFit.Contain)
          .backgroundColor(media.placeholderColor ?? this.palette.mat)
      } else {
        ArtVennArtworkPlate({
          itemId: item.target.id,
          mediaId: media.id,
          title: item.title,
          subtitle: media.alt,
          isDark: this.isDark,
          allowQaShowcase: this.qaShowcaseEnabled
        })
          .width('100%')
          .height(heightVp)
      }

      if (isFirst && province !== undefined && province.length > 0) {
        Text(province)
          .fontFamily(ArtVennFontRegistry.resolveFamily('interface'))
          .fontSize(11)
          .fontWeight(FontWeight.Medium)
          .fontColor(this.palette.ink)
          .padding({ left: 10, right: 10, top: 4, bottom: 4 })
          .borderRadius(12)
          .backgroundColor(this.isDark ? '#CC2B2925' : '#D9FCFAF5')
          .backgroundBlurStyle(this.highContrast ? BlurStyle.NONE : BlurStyle.COMPONENT_THICK)
          .margin({ top: 10, right: 10 })
      }
    }
    .width('100%')
    .height(heightVp)
    .borderRadius(HDS_INNER_RADIUS_VP)
    .clip(true)
  }

  @Builder
  CardQuickMenu(item: DiscoverItem) {
    Menu() {
      MenuItem({
        symbolStartIcon: new SymbolGlyphModifier($r('sys.symbol.eye')).fontColor([this.palette.ink]),
        content: '展阅作品'
      })
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.onOpenItem(item, false);
        })
      MenuItem({
        symbolStartIcon: new SymbolGlyphModifier($r('sys.symbol.bookmark')).fontColor([this.palette.seal]),
        content: '收藏 / 取消收藏'
      })
        .onClick(() => {
          ArtVennHaptics.trigger('toggle_on');
          this.onQuickFavorite(item);
        })
      MenuItem({
        symbolStartIcon: new SymbolGlyphModifier($r('sys.symbol.share')).fontColor([this.palette.ink]),
        content: '分享链接'
      })
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.onQuickShare(item);
        })
      if (item.target.type === 'work' && item.authorId !== undefined && item.authorId.length > 0) {
        MenuItem({
          symbolStartIcon: new SymbolGlyphModifier($r('sys.symbol.person')).fontColor([this.palette.ink]),
          content: '查看作者主页'
        })
          .onClick(() => {
            if (item.authorId !== undefined) {
              this.onOpenAuthor(item.authorId);
            }
          })
      }
    }
  }

  @Builder
  CalligraphyPostCard(item: DiscoverItem) {
    Column({ space: 12 }) {
      // Author header ONLY on community user works (never fake headers on Catalog records)
      if (item.target.type === 'work' && item.authorId !== undefined && item.authorId.length > 0) {
        Row({ space: 10 }) {
          Column() {
            Text((item.contributors.length > 0 ? item.contributors[0].name : '书').slice(0, 1))
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(13)
              .fontColor(this.palette.ink)
          }
          .width(30)
          .height(30)
          .borderRadius(15)
          .justifyContent(FlexAlign.Center)
          .backgroundColor(this.palette.slot)

          Text(item.contributors.length > 0 ? item.contributors[0].name : '社区作者')
            .fontFamily(ArtVennFontRegistry.resolveFamily('interface'))
            .fontSize(14)
            .fontWeight(FontWeight.Medium)
            .fontColor(this.palette.ink)
            .layoutWeight(1)

          SymbolGlyph($r('sys.symbol.chevron_right'))
            .fontSize(14)
            .fontColor([this.palette.inkThird])
        }
        .width('100%')
        .padding({ left: 4, right: 4 })
        .onClick(() => {
          if (item.authorId !== undefined) {
            ArtVennHaptics.trigger('selection_tick');
            this.onOpenAuthor(item.authorId);
          }
        })
      }

      if (this.gallerySlides(item).length > 0) {
        Swiper() {
          ForEach(this.gallerySlides(item), (media: CatalogMediaItem, idx: number) => {
            this.ArtworkSlide(
              item,
              media,
              this.stageHeightForItem(item),
              item.target.type === 'catalog' ? item.province : undefined,
              idx === 0
            )
          }, (media: CatalogMediaItem, idx: number) => `${item.target.id}_${media.id}_${idx}`)

          // Trailing colophon preview card at end of RTL scroll
          Column({ space: 12 }) {
            Column() {
              SymbolGlyph($r('sys.symbol.ellipsis_message'))
                .fontSize(26)
                .fontColor([this.palette.seal])
            }
            .width(54)
            .height(54)
            .borderRadius(27)
            .justifyContent(FlexAlign.Center)
            .backgroundColor(this.palette.sealWash)

            Text('展阅题跋与释文')
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(20)
              .fontColor(this.palette.ink)
            Text('轻点进入完整卷轴、高清缩放与历代题跋')
              .fontSize(13)
              .fontColor(this.palette.inkThird)
          }
          .width('100%')
          .height(this.stageHeightForItem(item))
          .borderRadius(HDS_INNER_RADIUS_VP)
          .justifyContent(FlexAlign.Center)
          .alignItems(HorizontalAlign.Center)
          .backgroundColor(this.palette.grouped)
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.onOpenItem(item, true);
          })
        }
        .direction(Direction.Rtl)
        .loop(false)
        .indicator(
          this.gallerySlides(item).length > 1
            ? new DotIndicator()
              .color(this.palette.borderRule)
              .selectedColor(this.palette.seal)
              .itemWidth(6)
              .itemHeight(6)
              .selectedItemWidth(16)
              .selectedItemHeight(6)
            : false
        )
        .width('100%')
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.onOpenItem(item, false);
        })
      } else {
        ArtVennArtworkPlate({
          itemId: item.target.id,
          title: item.title,
          subtitle: '暂无公开图像',
          isDark: this.isDark,
          allowQaShowcase: this.qaShowcaseEnabled
        })
          .width('100%')
          .height(176)
          .borderRadius(HDS_INNER_RADIUS_VP)
          .clip(true)
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.onOpenItem(item, false);
          })
      }

      // Clean HarmonyOS 6 card body typography & quick action row
      Column({ space: 6 }) {
        Text(item.title)
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(21)
          .fontColor(this.palette.ink)
          .maxLines(2)
          .textOverflow({ overflow: TextOverflow.Ellipsis })

        if (item.periodLabel !== undefined || item.scriptStyle !== undefined) {
          Row({ space: 6 }) {
            if (item.periodLabel !== undefined && item.periodLabel.length > 0) {
              Text(item.periodLabel)
                .fontSize(12)
                .fontColor(this.palette.inkSecond)
                .padding({ left: 8, right: 8, top: 3, bottom: 3 })
                .borderRadius(10)
                .backgroundColor(this.palette.slot)
            }
            if (item.scriptStyle !== undefined && item.scriptStyle.length > 0) {
              Text(item.scriptStyle)
                .fontSize(12)
                .fontColor(this.palette.seal)
                .padding({ left: 8, right: 8, top: 3, bottom: 3 })
                .borderRadius(10)
                .backgroundColor(this.palette.sealWash)
            }
          }
        }

        if (item.excerpt !== undefined && item.excerpt.length > 0) {
          Text(item.excerpt)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(15)
            .lineHeight(24)
            .fontColor(this.palette.inkSecond)
            .maxLines(3)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .padding({ top: 2 })
        }

        Row({ space: 18 }) {
          Row({ space: 5 }) {
            SymbolGlyph($r('sys.symbol.ellipsis_message'))
              .fontSize(16)
              .fontColor([this.palette.inkThird])
            Text('题跋')
              .fontSize(12)
              .fontColor(this.palette.inkThird)
          }
          .padding({ top: 6, bottom: 2 })
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.onOpenItem(item, true);
          })

          Row({ space: 5 }) {
            SymbolGlyph($r('sys.symbol.bookmark'))
              .fontSize(16)
              .fontColor([this.palette.inkThird])
            Text('收藏')
              .fontSize(12)
              .fontColor(this.palette.inkThird)
          }
          .padding({ top: 6, bottom: 2 })
          .onClick(() => {
            ArtVennHaptics.trigger('toggle_on');
            this.onQuickFavorite(item);
          })

          Row({ space: 5 }) {
            SymbolGlyph($r('sys.symbol.share'))
              .fontSize(16)
              .fontColor([this.palette.inkThird])
            Text('分享')
              .fontSize(12)
              .fontColor(this.palette.inkThird)
          }
          .padding({ top: 6, bottom: 2 })
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.onQuickShare(item);
          })

          Blank()

          Row({ space: 4 }) {
            Text('展阅')
              .fontSize(12)
              .fontWeight(FontWeight.Medium)
              .fontColor(this.palette.seal)
            SymbolGlyph($r('sys.symbol.chevron_right'))
              .fontSize(12)
              .fontColor([this.palette.seal])
          }
          .padding({ top: 6, bottom: 2 })
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.onOpenItem(item, false);
          })
        }
        .width('100%')
        .padding({ top: 4 })
      }
      .width('100%')
      .padding({ left: 4, right: 4 })
      .alignItems(HorizontalAlign.Start)
      .onClick(() => {
        ArtVennHaptics.trigger('selection_tick');
        this.onOpenItem(item, false);
      })
    }
    .width('100%')
    .padding(12)
    .borderRadius(HDS_CARD_RADIUS_VP)
    .backgroundColor(this.palette.raised)
    .shadow(this.isDark ? undefined : ShadowStyle.OUTER_DEFAULT_XS)
    .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.99 })
    .bindContextMenu(this.CardQuickMenu(item), ResponseType.LongPress)
  }

  @Builder
  InterestCard() {
    Column({ space: 14 }) {
      Row() {
        Row({ space: 8 }) {
          SymbolGlyph($r('sys.symbol.wand_and_stars_fill'))
            .fontSize(18)
            .fontColor([this.palette.seal])
          Text('择所好')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(19)
            .fontColor(this.palette.ink)
        }
        .layoutWeight(1)

        Text('略过')
          .fontSize(13)
          .fontColor(this.palette.inkThird)
          .padding({ left: 8, right: 4, top: 4, bottom: 4 })
          .onClick(() => {
            this.store.dismissInterestCard();
          })
      }
      .width('100%')

      Text('选择至多 12 项偏好的书体、朝代或门类，保存在当前设备。')
        .fontSize(13)
        .fontColor(this.palette.inkSecond)
        .width('100%')

      Flex({ wrap: FlexWrap.Wrap }) {
        ForEach(this.store.interestOptions, (option: DiscoverInterestOption) => {
          Text(option.label)
            .fontSize(13)
            .fontColor(this.isInterestSelected(option) ? this.palette.onSeal : this.palette.inkSecond)
            .padding({ left: 13, right: 13, top: 7, bottom: 7 })
            .margin({ right: 8, bottom: 8 })
            .borderRadius(16)
            .backgroundColor(this.isInterestSelected(option) ? this.palette.seal : this.palette.slot)
            .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.95 })
            .onClick(() => {
              ArtVennHaptics.trigger('toggle_on');
              this.store.toggleInterest(option.dimension as InterestDimension, option.value);
            })
        }, (option: DiscoverInterestOption) => `${option.dimension}:${option.value}`)
      }
      .width('100%')

      Row({ space: 12 }) {
        Button('按此偏好更新发现')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.seal)
          .fontColor(this.palette.onSeal)
          .fontSize(14)
          .height(40)
          .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.96 })
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.store.dismissInterestCard();
            this.store.loadInitial(true);
          })

        Row({ space: 4 }) {
          Text('隐私政策')
            .fontSize(12)
            .fontColor(this.palette.inkThird)
          SymbolGlyph($r('sys.symbol.arrow_up_right'))
            .fontSize(11)
            .fontColor([this.palette.inkThird])
        }
        .padding({ left: 6, right: 6, top: 8, bottom: 8 })
        .onClick(() => {
          this.onOpenPrivacy();
        })
      }
      .width('100%')
    }
    .width('100%')
    .padding(18)
    .borderRadius(HDS_CARD_RADIUS_VP)
    .backgroundColor(this.palette.raised)
    .shadow(this.isDark ? undefined : ShadowStyle.OUTER_DEFAULT_XS)
  }

  @Builder
  FeedFooter(bottomClearanceVp: number) {
    Column({ space: 12 }) {
      if (this.store.loadingMore) {
        LoadingProgress().width(24).height(24).color(this.palette.seal)
      } else if (this.store.queueRefusedInSession) {
        Text(this.store.errorMessage.length > 0 ? this.store.errorMessage : '当前发现顺序已更新')
          .fontSize(13)
          .fontColor(this.palette.inkSecond)
          .textAlign(TextAlign.Center)
        Button('再看一轮')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.seal)
          .fontColor(this.palette.onSeal)
          .height(38)
          .onClick(() => {
            this.store.restartRound();
          })
      } else if (!this.store.hasMore && this.store.exhaustionConfirmed) {
        Text('已览尽此卷')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(14)
          .fontColor(this.palette.inkThird)
        Button('再看一轮')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.raised)
          .fontColor(this.palette.ink)
          .height(38)
          .onClick(() => {
            this.store.restartRound();
          })
      }
    }
    .width('100%')
    .padding({ top: 14, bottom: bottomClearanceVp })
    .alignItems(HorizontalAlign.Center)
  }

  @Builder
  NormalModeGrid() {
    WaterFlow({ scroller: this.normalScroller, footer: this.FeedFooter(HDS_FLOATING_TAB_CLEARANCE_VP) }) {
      ForEach(this.store.items, (item: DiscoverItem) => {
        FlowItem() {
          Column({ space: 8 }) {
            if (item.media !== undefined) {
              this.ArtworkSlide(
                item,
                item.media,
                Math.round(168 * clampDiscoverStageAspectRatio(item.media.width, item.media.height)),
                item.target.type === 'catalog' ? item.province : undefined,
                true
              )
            } else {
              ArtVennArtworkPlate({
                itemId: item.target.id,
                title: item.title,
                subtitle: '暂无公开图像',
                isDark: this.isDark,
                allowQaShowcase: this.qaShowcaseEnabled
              })
                .width('100%')
                .height(140)
                .borderRadius(HDS_INNER_RADIUS_VP)
                .clip(true)
            }

            Column({ space: 3 }) {
              Text(item.title)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(HARMONY_TYPOGRAPHY.cardTitleFp)
                .fontColor(this.palette.ink)
                .maxLines(2)
                .textOverflow({ overflow: TextOverflow.Ellipsis })
                .width('100%')

              if (item.periodLabel !== undefined) {
                Text(item.periodLabel)
                  .fontSize(11)
                  .fontColor(this.palette.inkThird)
                  .maxLines(1)
                  .width('100%')
              }
            }
            .width('100%')
            .padding({ left: 4, right: 4, bottom: 4 })
          }
          .width('100%')
          .padding(8)
          .borderRadius(18)
          .backgroundColor(this.palette.raised)
          .shadow(this.isDark ? undefined : ShadowStyle.OUTER_DEFAULT_XS)
          .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.97 })
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.onOpenItem(item, false);
          })
          .bindContextMenu(this.CardQuickMenu(item), ResponseType.LongPress)
        }
      }, (item: DiscoverItem, idx: number) => `${item.target.type}:${item.target.id}_${idx}`)
    }
    .columnsTemplate('1fr 1fr')
    .columnsGap(12)
    .rowsGap(12)
    .edgeEffect(EdgeEffect.Spring)
    .padding({
      left: HARMONY_SPACING.sideMarginVp,
      right: HARMONY_SPACING.sideMarginVp,
      top: HDS_HEADER_CLEARANCE_VP
    })
    .width('100%')
    .height('100%')
    .onScrollIndex((first: number) => {
      for (let i = 0; i < first; i++) {
        this.store.markCardPassed(i);
      }
    })
    .onReachEnd(() => {
      this.store.loadNextPage();
    })
  }

  build() {
    HdsNavigation(this.tabNavStack) {
      if (this.store.loadState === 'loading' && this.store.items.length === 0) {
        Column({ space: 12 }) {
          LoadingProgress().width(30).height(30).color(this.palette.seal)
          Text('正在展卷…')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(15)
            .fontColor(this.palette.inkThird)
        }
        .width('100%')
        .height('100%')
        .justifyContent(FlexAlign.Center)
      } else if (this.store.loadState === 'error' && this.store.items.length === 0) {
        Column() {
          HdsEmptyStateView({
            symbol: $r('sys.symbol.exclamationmark_circle'),
            headline: '暂时无法载入发现内容',
            body: this.store.errorMessage.length > 0 ? this.store.errorMessage : '暂时无法载入发现内容，请检查网络后重试。',
            primaryActionLabel: this.onEnableQaShowcase !== undefined ? '载入全量模拟内容' : '重试',
            secondaryActionLabel: this.onEnableQaShowcase !== undefined ? '重试连接' : '打开设置',
            isDark: this.isDark,
            onPrimaryAction: () => {
              if (this.onEnableQaShowcase !== undefined) {
                this.onEnableQaShowcase();
              } else {
                this.store.loadInitial(true);
              }
            },
            onSecondaryAction: () => {
              if (this.onEnableQaShowcase !== undefined) {
                this.store.loadInitial(true);
              } else {
                this.onOpenSettings();
              }
            }
          })
        }
        .width('100%')
        .height('100%')
        .padding({ left: 20, right: 20, top: HDS_HEADER_CLEARANCE_VP, bottom: HDS_FLOATING_TAB_CLEARANCE_VP })
        .justifyContent(FlexAlign.Center)
      } else if (this.store.loadState === 'empty') {
        Column() {
          HdsEmptyStateView({
            symbol: $r('sys.symbol.discover'),
            headline: '此刻尚无可展之卷',
            body: '重新整理发现序卷或调整推荐偏好。',
            primaryActionLabel: '再看一轮',
            isDark: this.isDark,
            onPrimaryAction: () => {
              this.store.restartRound();
            }
          })
        }
        .width('100%')
        .height('100%')
        .padding({ left: 20, right: 20, top: HDS_HEADER_CLEARANCE_VP, bottom: HDS_FLOATING_TAB_CLEARANCE_VP })
        .justifyContent(FlexAlign.Center)
      } else {
        Refresh({ refreshing: this.store.refreshing }) {
          if (this.feedLayout === 'normal') {
            this.NormalModeGrid()
          } else {
            List({ space: 18, scroller: this.listScroller }) {
              ForEach(this.store.items, (item: DiscoverItem, idx: number) => {
                ListItem() {
                  Column({ space: 18 }) {
                    this.CalligraphyPostCard(item)
                    if (idx === INTEREST_CARD_AFTER_INDEX && this.store.interestCardVisible) {
                      this.InterestCard()
                    }
                  }
                  .width('100%')
                  .constraintSize({ maxWidth: HARMONY_SPACING.readingContainerMaxVp })
                }
                .width('100%')
                .align(Alignment.Top)
              }, (item: DiscoverItem, idx: number) => `${item.target.type}:${item.target.id}_${idx}`)

              ListItem() {
                this.FeedFooter(HDS_FLOATING_TAB_CLEARANCE_VP)
              }
            }
            .padding({
              left: HARMONY_SPACING.sideMarginVp,
              right: HARMONY_SPACING.sideMarginVp,
              top: HDS_HEADER_CLEARANCE_VP
            })
            .width('100%')
            .height('100%')
            .edgeEffect(EdgeEffect.Spring)
            .scrollBar(BarState.Off)
            .onAppear(() => {
              if (!this.restoredScrollOnce && this.initialScrollIndex > 0 && this.initialScrollIndex < this.store.items.length) {
                this.restoredScrollOnce = true;
                this.listScroller.scrollToIndex(this.initialScrollIndex, false);
              }
            })
            .onScrollIndex((first: number) => {
              this.onScrollIndexChanged(first);
              for (let i = 0; i < first; i++) {
                this.store.markCardPassed(i);
              }
            })
            .onReachEnd(() => {
              this.store.loadNextPage();
            })
          }
        }
        .onRefreshing(() => {
          this.store.loadInitial(true);
        })
        .width('100%')
        .height('100%')
      }
    }
    .mode(NavigationMode.Stack)
    .titleMode(HdsNavigationTitleMode.FREE)
    .bindToScrollable([this.listScroller, this.normalScroller])
    .titleBar({
      style: buildHdsTitleBarStyle(this.palette, this.isDark, this.highContrast),
      content: {
        title: {
          mainTitle: '发现',
          subTitle: this.store.qaScenario !== 'live_backend' ? 'QA 预览模式' : undefined
        },
        menu: {
          value: [
            {
              content: {
                label: '发布作品',
                icon: new SymbolGlyphModifier($r('sys.symbol.plus')).fontColor([this.palette.seal]),
                action: () => {
                  ArtVennHaptics.trigger('selection_tick');
                  this.onOpenComposer();
                }
              }
            },
            {
              content: {
                label: this.feedLayout === 'calligraphy' ? '切换双列' : '切换书法横卷',
                icon: new SymbolGlyphModifier(
                  this.feedLayout === 'calligraphy'
                    ? $r('sys.symbol.square_grid_2x2')
                    : $r('sys.symbol.rectangle_split_3x1')
                ).fontColor([this.palette.ink]),
                action: () => {
                  ArtVennHaptics.trigger('selection_tick');
                  this.onToggleLayout();
                }
              }
            },
            {
              content: {
                label: '设置',
                icon: new SymbolGlyphModifier($r('sys.symbol.gearshape')).fontColor([this.palette.ink]),
                action: () => {
                  ArtVennHaptics.trigger('selection_tick');
                  this.onOpenSettings();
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
