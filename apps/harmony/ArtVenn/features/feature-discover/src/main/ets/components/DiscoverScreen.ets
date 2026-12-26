import {
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HARMONY_TYPOGRAPHY,
  HarmonyPalette,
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
 * Cardless, whitespace-separated Discover feed (HD2 & HM04):
 * - Calligraphy mode (single column): frameless square RTL Swiper roll on `mat`
 *   ground with trailing colophon preview page, province badge only on Catalog
 *   records, 36 vp breathing space between posts (计白当黑).
 * - Normal mode (two-column WaterFlow): clean unframed works + 15 fp serif titles.
 * - Zero floating toast spam; honest inline states and in-feed interest card.
 */
@ComponentV2
export struct DiscoverScreen {
  @Param @Require store: DiscoverFeedStore;
  @Param @Require feedLayout: FeedLayoutPreference;
  @Param @Require backendOrigin: string;
  @Param allowLoopbackHttp: boolean = true;
  @Param isDark: boolean = false;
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

  private readonly listScroller: Scroller = new Scroller();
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
    const width = Math.max(240, Math.min(this.stageWidthVp, 680));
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
  TopBar() {
    Row() {
      Row({ space: 10 }) {
        Text('发现')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(HARMONY_TYPOGRAPHY.pageTitleFp)
          .fontWeight(FontWeight.Medium)
          .fontColor(this.palette.ink)

        if (this.store.qaScenario !== 'live_backend') {
          Text('QA')
            .fontSize(11)
            .fontWeight(FontWeight.Medium)
            .fontColor(this.palette.onSeal)
            .padding({ left: 6, right: 6, top: 2, bottom: 2 })
            .borderRadius(HARMONY_RADII.sealStampVp)
            .backgroundColor(this.palette.seal)
        }
      }
      .layoutWeight(1)

      Row({ space: 12 }) {
        Text('＋')
          .fontFamily(ArtVennFontRegistry.resolveFamily('interface'))
          .fontSize(16)
          .fontWeight(FontWeight.Medium)
          .fontColor(this.palette.onSeal)
          .width(34)
          .height(34)
          .textAlign(TextAlign.Center)
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.palette.seal)
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.onOpenComposer();
          })

        Text(this.feedLayout === 'calligraphy' ? '双列' : '书法')
          .fontFamily(ArtVennFontRegistry.resolveFamily('interface'))
          .fontSize(13)
          .fontColor(this.palette.inkSecond)
          .padding({ left: 10, right: 10, top: 6, bottom: 6 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.palette.slot)
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.onToggleLayout();
          })

        Text('设置')
          .fontFamily(ArtVennFontRegistry.resolveFamily('interface'))
          .fontSize(13)
          .fontColor(this.palette.inkSecond)
          .padding({ left: 10, right: 10, top: 6, bottom: 6 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.palette.slot)
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.onOpenSettings();
          })
      }
    }
    .width('100%')
    .padding({
      left: HARMONY_SPACING.sideMarginVp,
      right: HARMONY_SPACING.sideMarginVp,
      top: 10,
      bottom: HARMONY_SPACING.underBarVp
    })
  }

  @Builder
  ArtworkSlide(media: CatalogMediaItem, heightVp: number, province: string | undefined, isFirst: boolean) {
    Stack({ alignContent: Alignment.TopEnd }) {
      if (this.resolveImageSrc(media, 960).length > 0) {
        Image(this.resolveImageSrc(media, 960))
          .width('100%')
          .height(heightVp)
          .objectFit(ImageFit.Contain)
          .backgroundColor(media.placeholderColor ?? this.palette.mat)
      } else {
        Column({ space: 8 }) {
          Text(media.alt.length > 0 ? media.alt : '碑帖展陈')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(16)
            .fontColor(this.palette.inkThird)
            .textAlign(TextAlign.Center)
            .padding({ left: 20, right: 20 })
          Text(`${media.width} × ${media.height}`)
            .fontSize(11)
            .fontColor(this.palette.inkDisabled)
        }
        .width('100%')
        .height(heightVp)
        .justifyContent(FlexAlign.Center)
        .alignItems(HorizontalAlign.Center)
        .backgroundColor(media.placeholderColor ?? this.palette.mat)
      }

      if (isFirst && province !== undefined && province.length > 0) {
        Text(province)
          .fontFamily(ArtVennFontRegistry.resolveFamily('interface'))
          .fontSize(11)
          .fontColor(this.palette.inkSecond)
          .padding({ left: 7, right: 7, top: 3, bottom: 3 })
          .backgroundColor(this.palette.raised)
          .opacity(0.92)
          .margin({ top: 10, right: 10 })
      }
    }
    .width('100%')
    .height(heightVp)
    .borderRadius(HARMONY_RADII.artworkVp)
  }

  @Builder
  CardQuickMenu(item: DiscoverItem) {
    Menu() {
      MenuItem({ content: '展阅作品' })
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.onOpenItem(item, false);
        })
      MenuItem({ content: '收藏 / 取消收藏' })
        .onClick(() => {
          ArtVennHaptics.trigger('toggle_on');
          this.onQuickFavorite(item);
        })
      MenuItem({ content: '分享链接' })
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.onQuickShare(item);
        })
      if (item.target.type === 'work' && item.authorId !== undefined && item.authorId.length > 0) {
        MenuItem({ content: '查看作者主页' })
          .onClick(() => {
            if (item.authorId !== undefined) {
              this.onOpenAuthor(item.authorId);
            }
          })
      }
    }
  }

  @Builder
  CalligraphyPost(item: DiscoverItem) {
    Column({ space: 12 }) {
      // HD2: Author header ONLY on user work posts — NEVER fake author headers on Catalog records!
      if (item.target.type === 'work' && item.authorId !== undefined && item.authorId.length > 0) {
        Row({ space: 8 }) {
          Column() {
            Text((item.contributors.length > 0 ? item.contributors[0].name : '书').slice(0, 1))
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(12)
              .fontColor(this.palette.ink)
          }
          .width(24)
          .height(24)
          .borderRadius(12)
          .justifyContent(FlexAlign.Center)
          .backgroundColor(this.palette.slot)

          Text(item.contributors.length > 0 ? item.contributors[0].name : '社区作者')
            .fontFamily(ArtVennFontRegistry.resolveFamily('interface'))
            .fontSize(13)
            .fontColor(this.palette.inkSecond)
            .layoutWeight(1)

          Text('主页 →')
            .fontSize(11)
            .fontColor(this.palette.inkThird)
        }
        .width('100%')
        .padding({ bottom: 2 })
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
              media,
              this.stageHeightForItem(item),
              item.target.type === 'catalog' ? item.province : undefined,
              idx === 0
            )
          }, (media: CatalogMediaItem, idx: number) => `${item.target.id}_${media.id}_${idx}`)

          // Trailing colophon preview page at the end of the RTL roll (HD2).
          Column({ space: 10 }) {
            Text('题 跋')
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(22)
              .fontColor(this.palette.seal)
            Text('继续翻阅进入作品题跋与释文档案')
              .fontSize(13)
              .fontColor(this.palette.inkThird)
          }
          .width('100%')
          .height(this.stageHeightForItem(item))
          .justifyContent(FlexAlign.Center)
          .alignItems(HorizontalAlign.Center)
          .backgroundColor(this.palette.paper)
          .border({ width: 0.6, color: this.palette.borderRule })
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
              .selectedItemWidth(14)
              .selectedItemHeight(6)
            : false
        )
        .width('100%')
        .onClick(() => {
          this.onOpenItem(item, false);
        })
      } else {
        Column({ space: 6 }) {
          Text('暂无展陈图像')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(15)
            .fontColor(this.palette.inkThird)
        }
        .width('100%')
        .height(140)
        .justifyContent(FlexAlign.Center)
        .alignItems(HorizontalAlign.Center)
        .backgroundColor(this.palette.mat)
        .onClick(() => {
          this.onOpenItem(item, false);
        })
      }

      // Quiet editorial typography beneath the frameless work — no card chrome.
      Column({ space: 6 }) {
        Text(item.title)
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(HARMONY_TYPOGRAPHY.feedTitleFp)
          .fontColor(this.palette.ink)
          .maxLines(2)
          .textOverflow({ overflow: TextOverflow.Ellipsis })

        if (item.periodLabel !== undefined || item.scriptStyle !== undefined) {
          Text([item.periodLabel ?? '', item.scriptStyle ?? ''].filter((s: string) => s.length > 0).join(' · '))
            .fontFamily(ArtVennFontRegistry.resolveFamily('interface'))
            .fontSize(HARMONY_TYPOGRAPHY.metadataFp)
            .fontColor(this.palette.inkThird)
        }

        if (item.excerpt !== undefined && item.excerpt.length > 0) {
          Text(item.excerpt)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(HARMONY_TYPOGRAPHY.feedExcerptFp)
            .lineHeight(26)
            .fontColor(this.palette.inkSecond)
            .maxLines(3)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
        }
      }
      .width('100%')
      .alignItems(HorizontalAlign.Start)
      .onClick(() => {
        this.onOpenItem(item, false);
      })
    }
    .width('100%')
    .bindContextMenu(this.CardQuickMenu(item), ResponseType.LongPress)
  }

  @Builder
  InterestCard() {
    Column({ space: 12 }) {
      Row() {
        Text('择所好')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(18)
          .fontColor(this.palette.ink)
          .layoutWeight(1)
        Text('略过')
          .fontSize(13)
          .fontColor(this.palette.inkThird)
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
            .fontColor(this.isInterestSelected(option) ? this.palette.seal : this.palette.inkSecond)
            .padding({ left: 12, right: 12, top: 7, bottom: 7 })
            .margin({ right: 8, bottom: 8 })
            .borderRadius(HARMONY_RADII.filterCellVp)
            .backgroundColor(this.isInterestSelected(option) ? this.palette.sealWash : this.palette.grouped)
            .border({
              width: 0.8,
              color: this.isInterestSelected(option) ? this.palette.seal : this.palette.borderRule
            })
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
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.store.dismissInterestCard();
            this.store.loadInitial(true);
          })

        Text('隐私政策 ↗')
          .fontSize(12)
          .fontColor(this.palette.inkThird)
          .padding({ left: 6, right: 6, top: 8, bottom: 8 })
          .onClick(() => {
            this.onOpenPrivacy();
          })
      }
      .width('100%')
    }
    .width('100%')
    .padding(16)
    .border({ width: 0.6, color: this.palette.borderRule })
    .backgroundColor(this.palette.grouped)
  }

  @Builder
  NormalFooter() {
    Column({ space: 10 }) {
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
          .backgroundColor(this.palette.slot)
          .fontColor(this.palette.ink)
          .height(38)
          .onClick(() => {
            this.store.restartRound();
          })
      }
    }
    .width('100%')
    .padding({ top: 14, bottom: 40 })
    .alignItems(HorizontalAlign.Center)
  }

  @Builder
  NormalModeGrid() {
    WaterFlow({ footer: this.NormalFooter() }) {
      ForEach(this.store.items, (item: DiscoverItem) => {
        FlowItem() {
          Column({ space: 8 }) {
            if (item.media !== undefined) {
              this.ArtworkSlide(
                item.media,
                Math.round(170 * clampDiscoverStageAspectRatio(item.media.width, item.media.height)),
                item.target.type === 'catalog' ? item.province : undefined,
                true
              )
            } else {
              Column() {
                Text('无图')
                  .fontSize(12)
                  .fontColor(this.palette.inkThird)
              }
              .width('100%')
              .height(140)
              .justifyContent(FlexAlign.Center)
              .backgroundColor(this.palette.mat)
            }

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
          .padding({ bottom: 16 })
          .onClick(() => {
            this.onOpenItem(item, false);
          })
          .bindContextMenu(this.CardQuickMenu(item), ResponseType.LongPress)
        }
      }, (item: DiscoverItem, idx: number) => `${item.target.type}:${item.target.id}_${idx}`)
    }
    .columnsTemplate('1fr 1fr')
    .columnsGap(12)
    .rowsGap(16)
    .padding({
      left: HARMONY_SPACING.sideMarginVp,
      right: HARMONY_SPACING.sideMarginVp,
      bottom: 32
    })
    .width('100%')
    .layoutWeight(1)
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
    Column() {
      this.TopBar()

      if (this.store.loadState === 'loading' && this.store.items.length === 0) {
        Column({ space: 12 }) {
          LoadingProgress().width(28).height(28).color(this.palette.seal)
          Text('正在展卷…')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(15)
            .fontColor(this.palette.inkThird)
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.loadState === 'error' && this.store.items.length === 0) {
        Column({ space: 14 }) {
          Text(this.store.errorMessage.length > 0 ? this.store.errorMessage : '暂时无法载入发现内容。')
            .fontSize(14)
            .fontColor(this.palette.inkSecond)
            .textAlign(TextAlign.Center)
          Button('重试')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .height(40)
            .onClick(() => {
              this.store.loadInitial(true);
            })
        }
        .width('100%')
        .layoutWeight(1)
        .padding(32)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.loadState === 'empty') {
        Column({ space: 14 }) {
          Text('此刻尚无可展之卷')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(18)
            .fontColor(this.palette.inkSecond)
          Button('再看一轮')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .height(40)
            .onClick(() => {
              this.store.restartRound();
            })
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else {
        Refresh({ refreshing: this.store.refreshing }) {
          if (this.feedLayout === 'normal') {
            this.NormalModeGrid()
          } else {
            List({ space: HARMONY_SPACING.postGapVp, scroller: this.listScroller }) {
              ForEach(this.store.items, (item: DiscoverItem, idx: number) => {
                ListItem() {
                  Column({ space: HARMONY_SPACING.postGapVp }) {
                    this.CalligraphyPost(item)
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
                Column({ space: 10 }) {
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
                      .backgroundColor(this.palette.slot)
                      .fontColor(this.palette.ink)
                      .height(38)
                      .onClick(() => {
                        this.store.restartRound();
                      })
                  }
                }
                .width('100%')
                .padding({ top: 12, bottom: 40 })
                .alignItems(HorizontalAlign.Center)
              }
            }
            .padding({
              left: HARMONY_SPACING.sideMarginVp,
              right: HARMONY_SPACING.sideMarginVp
            })
            .width('100%')
            .height('100%')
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
        .layoutWeight(1)
        .width('100%')
      }
    }
    .width('100%')
    .height('100%')
  }
}
