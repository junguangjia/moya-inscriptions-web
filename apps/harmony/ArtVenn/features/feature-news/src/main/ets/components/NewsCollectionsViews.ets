import {
  ART_VENN_ADAPTIVE,
  ART_VENN_WINDOW_INSETS,
  ArtVennArtworkPlate,
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HDS_CARD_RADIUS_VP,
  HarmonyPalette,
  HdsEmptyStateView,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import {
  ArticleCollectionSummary,
  ArticleSummary
} from '@artvenn/core-model';
import { NewsStore } from '../state/NewsStore';

interface ExhibitionHighlight {
  readonly id: string;
  readonly linkedArticleId: string;
  readonly stageEyebrow: string;
  readonly title: string;
  readonly venue: string;
  readonly dateSpan: string;
  readonly hours: string;
  readonly ticket: string;
}

const CURATED_EXHIBITIONS: ReadonlyArray<ExhibitionHighlight> = [
  {
    id: 'exh-shimen',
    linkedArticleId: '',
    stageEyebrow: '正在展出 · 还剩 18 天',
    title: '汉魏摩崖特展：褒斜道与石门汉刻善本汇观',
    venue: '陕西碑林博物馆 · 临展一厅',
    dateSpan: '2026.11.15 – 2027.01.14',
    hours: '周二至周日 09:00–17:30（周一闭馆）',
    ticket: '凭馆藏通票预约入场'
  },
  {
    id: 'exh-songyuan',
    linkedArticleId: '',
    stageEyebrow: '正在展出',
    title: '尺牍千秋：宋元行草手札与题跋墨迹展',
    venue: '上海博物馆东馆 · 书画馆',
    dateSpan: '2026.12.01 – 2027.02.28',
    hours: '每日 10:00–18:00（周二闭馆）',
    ticket: '免费免预约'
  },
  {
    id: 'exh-jinshi',
    linkedArticleId: '',
    stageEyebrow: '6 天后开幕',
    title: '金石永年：清代碑学名家旧藏善拓特展',
    venue: '浙江美术馆 · 四号厅',
    dateSpan: '2027.01.01 – 2027.03.16',
    hours: '周二至周日 09:00–17:00',
    ticket: '特展票 30 元'
  }
];

/**
 * Pure HarmonyOS 6 HDS `近闻 › 资讯` Rhythm (Section G.4 / ArtVenn v0.3):
 * - Card 0 (and every 6th story): `LeadCard` (`22vp` `Color.raised`, full-width `3:2` photo,
 *   seal-red eyebrow, `24fp` Song title, 3-line summary, `byline · date`).
 * - Directly below Card 0: Horizontal `展览` (`ExhibitionShelf`) with snapping cards,
 *   dynamic seal-red stage eyebrow (`正在展出` / `还剩 N 天` / `N 天后开幕`), and `ExhibitionFacts` sheet.
 * - Remaining stories: Compact horizontal `StoryCard` (left text + right `108×108vp` `12vp`-radius square photo).
 */
@ComponentV2
export struct NewsArticlesListView {
  @Param @Require store: NewsStore;
  @Param isDark: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param resolveMediaUrl: (rawSrc: string) => string = (s: string) => s;
  @Param onOpenArticle: (articleId: string) => void = () => {};
  @Param onEnableQaShowcase: (() => void) | undefined = undefined;

  @Local private selectedExhibition: ExhibitionHighlight | undefined = undefined;
  @Local private exhibitionSheetOpen: boolean = false;
  @Local private calendarSavedIds: string[] = [];
  @Local private measuredWidthVp: number = 0;

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Computed
  get effectiveWidthVp(): number {
    return this.measuredWidthVp > 180 ? this.measuredWidthVp : ART_VENN_ADAPTIVE.contentWidthVp;
  }

  @Computed
  get useEditorialSpread(): boolean {
    return this.effectiveWidthVp >= 560;
  }

  private coverSrcOf(item: ArticleSummary): string {
    if (item.managedCover !== undefined && item.managedCover !== null) {
      return this.resolveMediaUrl(item.managedCover.src);
    }
    if (item.cover !== null) {
      return this.resolveMediaUrl(item.cover.src);
    }
    return '';
  }

  private coverMediaIdOf(item: ArticleSummary): string {
    if (item.managedCover !== undefined && item.managedCover !== null) {
      return item.managedCover.id;
    }
    if (item.cover !== null) {
      return item.cover.id;
    }
    return '';
  }

  private hasCover(item: ArticleSummary): boolean {
    return this.coverSrcOf(item).length > 0 ||
      (this.qaShowcaseEnabled && (item.cover !== null || (item.managedCover !== undefined && item.managedCover !== null)));
  }

  private isLeadStory(index: number): boolean {
    return index === 0 || index % 6 === 0;
  }

  private isCalendarSaved(exhId: string): boolean {
    return this.calendarSavedIds.indexOf(exhId) >= 0;
  }

  @Builder
  LeadCardTextBlock(item: ArticleSummary) {
    Column({ space: 10 }) {
      Row({ space: 8 }) {
        Text(item.section ?? (item.presentation === 'academic' ? '研究专论' : '近闻要览'))
          .fontSize(12)
          .fontWeight(FontWeight.Medium)
          .fontColor(this.palette.seal)
        if (item.issue !== null) {
          Text(`· ${item.issue}`)
            .fontSize(12)
            .fontColor(this.palette.inkThird)
        }
      }
      .width('100%')

      Text(item.title)
        .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
        .fontSize(this.useEditorialSpread ? 22 : 24)
        .lineHeight(this.useEditorialSpread ? 30 : 32)
        .fontColor(this.palette.ink)
        .textShadow(ArtVennFontRegistry.computeHairlineShadow(24, this.palette.ink))
        .maxLines(3)
        .textOverflow({ overflow: TextOverflow.Ellipsis })
        .width('100%')

      if (item.summary !== null && item.summary.length > 0) {
        Text(item.summary)
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(15)
          .lineHeight(23)
          .fontColor(this.palette.inkSecond)
          .maxLines(3)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .width('100%')
      }

      Text(`${item.byline} · ${item.publishedAt.slice(0, 10)}`)
        .fontSize(12)
        .fontColor(this.palette.inkThird)
        .width('100%')
    }
    .alignItems(HorizontalAlign.Start)
    .width('100%')
  }

  @Builder
  LeadCardView(item: ArticleSummary) {
    if (this.useEditorialSpread && this.hasCover(item)) {
      // Unfolded foldable / tablet Editorial Hero Spread: Cover Left + Typography Right
      Row({ space: 18 }) {
        Column() {
          if (this.coverSrcOf(item).length > 0) {
            Image(this.coverSrcOf(item))
              .width('100%')
              .aspectRatio(1.45)
              .objectFit(ImageFit.Cover)
              .borderRadius(14)
              .backgroundColor(this.palette.mat)
          } else if (this.qaShowcaseEnabled) {
            Stack() {
              ArtVennArtworkPlate({
                itemId: item.id,
                mediaId: this.coverMediaIdOf(item),
                title: item.title,
                subtitle: item.section ?? '',
                isDark: this.isDark,
                allowQaShowcase: this.qaShowcaseEnabled
              })
                .width('100%')
                .height('100%')
            }
            .width('100%')
            .aspectRatio(1.45)
            .borderRadius(14)
            .clip(true)
          }
        }
        .layoutWeight(48)

        Column() {
          this.LeadCardTextBlock(item)
        }
        .layoutWeight(52)
        .alignItems(HorizontalAlign.Start)
      }
      .width('100%')
      .padding(18)
      .borderRadius(HDS_CARD_RADIUS_VP)
      .backgroundColor(this.palette.raised)
      .border({ width: 0.6, color: this.palette.borderRule })
      .alignItems(VerticalAlign.Center)
      .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.98 })
      .onClick(() => {
        ArtVennHaptics.trigger('selection_tick');
        this.onOpenArticle(item.id);
      })
    } else {
      Column({ space: 12 }) {
        if (this.coverSrcOf(item).length > 0) {
          Image(this.coverSrcOf(item))
            .width('100%')
            .aspectRatio(1.5)
            .objectFit(ImageFit.Cover)
            .borderRadius(14)
            .backgroundColor(this.palette.mat)
        } else if (this.qaShowcaseEnabled) {
          Stack() {
            ArtVennArtworkPlate({
              itemId: item.id,
              mediaId: this.coverMediaIdOf(item),
              title: item.title,
              subtitle: item.section ?? '',
              isDark: this.isDark,
              allowQaShowcase: this.qaShowcaseEnabled
            })
              .width('100%')
              .height('100%')
          }
          .width('100%')
          .aspectRatio(1.5)
          .borderRadius(14)
          .clip(true)
        }

        this.LeadCardTextBlock(item)
      }
      .width('100%')
      .padding(16)
      .borderRadius(HDS_CARD_RADIUS_VP)
      .backgroundColor(this.palette.raised)
      .border({ width: 0.6, color: this.palette.borderRule })
      .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.98 })
      .onClick(() => {
        ArtVennHaptics.trigger('selection_tick');
        this.onOpenArticle(item.id);
      })
    }
  }

  @Builder
  ExhibitionShelfSection() {
    Column({ space: 10 }) {
      Row() {
        Text('近期展览')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(18)
          .fontColor(this.palette.ink)
          .layoutWeight(1)
        Text('横滑查看展期')
          .fontSize(12)
          .fontColor(this.palette.inkThird)
      }
      .width('100%')

      Scroll() {
        Row({ space: 12 }) {
          ForEach(CURATED_EXHIBITIONS.slice(), (exh: ExhibitionHighlight) => {
            Column({ space: 8 }) {
              Stack() {
                ArtVennArtworkPlate({
                  itemId: exh.id,
                  mediaId: exh.id,
                  title: exh.title,
                  subtitle: exh.venue,
                  isDark: this.isDark,
                  allowQaShowcase: this.qaShowcaseEnabled
                })
                  .width('100%')
                  .height('100%')
              }
              .width('100%')
              .height(162)
              .borderRadius(12)
              .clip(true)

              Text(exh.stageEyebrow)
                .fontSize(11)
                .fontWeight(FontWeight.Medium)
                .fontColor(this.palette.seal)
                .width('100%')

              Text(exh.title)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(19)
                .lineHeight(26)
                .fontColor(this.palette.ink)
                .maxLines(2)
                .textOverflow({ overflow: TextOverflow.Ellipsis })
                .width('100%')

              Text(exh.venue)
                .fontSize(12)
                .fontColor(this.palette.inkSecond)
                .maxLines(1)
                .textOverflow({ overflow: TextOverflow.Ellipsis })
                .width('100%')

              Text(exh.dateSpan)
                .fontSize(12)
                .fontColor(this.palette.inkThird)
                .maxLines(1)
                .width('100%')
            }
            .width(288)
            .padding(14)
            .borderRadius(18)
            .backgroundColor(this.palette.raised)
            .border({ width: 0.6, color: this.palette.borderRule })
            .alignItems(HorizontalAlign.Start)
            .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.98 })
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.selectedExhibition = exh;
              this.exhibitionSheetOpen = true;
            })
          }, (exh: ExhibitionHighlight) => exh.id)
        }
      }
      .scrollable(ScrollDirection.Horizontal)
      .scrollBar(BarState.Off)
      .edgeEffect(EdgeEffect.Spring)
      .width('100%')
    }
    .width('100%')
    .padding({ top: 4, bottom: 4 })
  }

  @Builder
  StoryCardView(item: ArticleSummary) {
    Row({ space: 14 }) {
      Column({ space: 6 }) {
        Text(item.section ?? (item.presentation === 'academic' ? '研究' : '资讯'))
          .fontSize(11)
          .fontWeight(FontWeight.Medium)
          .fontColor(this.palette.seal)

        Text(item.title)
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(18)
          .lineHeight(25)
          .fontColor(this.palette.ink)
          .maxLines(2)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .width('100%')

        if (item.summary !== null && item.summary.length > 0) {
          Text(item.summary)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(14)
            .lineHeight(20)
            .fontColor(this.palette.inkSecond)
            .maxLines(2)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .width('100%')
        }

        Text(`${item.byline} · ${item.publishedAt.slice(0, 10)}`)
          .fontSize(12)
          .fontColor(this.palette.inkThird)
          .width('100%')
      }
      .layoutWeight(1)
      .alignItems(HorizontalAlign.Start)

      // Right 108×108vp 12vp-radius square thumbnail
      if (this.hasCover(item)) {
        Stack() {
          if (this.coverSrcOf(item).length > 0) {
            Image(this.coverSrcOf(item))
              .width(108)
              .height(108)
              .objectFit(ImageFit.Cover)
              .backgroundColor(this.palette.mat)
          } else {
            ArtVennArtworkPlate({
              itemId: item.id,
              mediaId: this.coverMediaIdOf(item),
              title: item.title,
              subtitle: item.section ?? '',
              isDark: this.isDark,
              allowQaShowcase: this.qaShowcaseEnabled
            })
              .width(108)
              .height(108)
          }
        }
        .width(108)
        .height(108)
        .borderRadius(12)
        .clip(true)
      }
    }
    .width('100%')
    .padding(16)
    .borderRadius(HDS_CARD_RADIUS_VP)
    .backgroundColor(this.palette.raised)
    .border({ width: 0.6, color: this.palette.borderRule })
    .alignItems(VerticalAlign.Center)
    .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.98 })
    .onClick(() => {
      ArtVennHaptics.trigger('selection_tick');
      this.onOpenArticle(item.id);
    })
  }

  @Builder
  ExhibitionFactsSheet() {
    Scroll() {
      Column({ space: 16 }) {
        if (this.selectedExhibition !== undefined) {
          Text(this.selectedExhibition.stageEyebrow)
            .fontSize(12)
            .fontWeight(FontWeight.Medium)
            .fontColor(this.palette.seal)
            .width('100%')

          Text(this.selectedExhibition.title)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(22)
            .lineHeight(30)
            .fontColor(this.palette.ink)
            .width('100%')

          Column({ space: 12 }) {
            Row() {
              Text('展期').fontSize(13).fontColor(this.palette.inkThird).width(72)
              Text(this.selectedExhibition.dateSpan).fontSize(14).fontColor(this.palette.ink).layoutWeight(1)
            }.width('100%')
            Divider().color(this.palette.borderRule)
            Row() {
              Text('地点').fontSize(13).fontColor(this.palette.inkThird).width(72)
              Text(this.selectedExhibition.venue).fontSize(14).fontColor(this.palette.ink).layoutWeight(1)
            }.width('100%')
            Divider().color(this.palette.borderRule)
            Row() {
              Text('开放时间').fontSize(13).fontColor(this.palette.inkThird).width(72)
              Text(this.selectedExhibition.hours).fontSize(14).fontColor(this.palette.ink).layoutWeight(1)
            }.width('100%')
            Divider().color(this.palette.borderRule)
            Row() {
              Text('票务').fontSize(13).fontColor(this.palette.inkThird).width(72)
              Text(this.selectedExhibition.ticket).fontSize(14).fontColor(this.palette.ink).layoutWeight(1)
            }.width('100%')
          }
          .width('100%')
          .padding(16)
          .borderRadius(18)
          .backgroundColor(this.palette.raised)

          Row({ space: 10 }) {
            Button(this.isCalendarSaved(this.selectedExhibition.id) ? '已加入看展提醒' : '加入日历提醒')
              .type(ButtonType.Capsule)
              .backgroundColor(this.isCalendarSaved(this.selectedExhibition.id) ? this.palette.grouped : this.palette.seal)
              .fontColor(this.isCalendarSaved(this.selectedExhibition.id) ? this.palette.inkSecond : this.palette.onSeal)
              .fontSize(13)
              .height(44)
              .layoutWeight(1)
              .onClick(() => {
                if (this.selectedExhibition !== undefined && !this.isCalendarSaved(this.selectedExhibition.id)) {
                  ArtVennHaptics.trigger('success');
                  const next = this.calendarSavedIds.slice();
                  next.push(this.selectedExhibition.id);
                  this.calendarSavedIds = next;
                }
              })

            if (this.store.articles.length > 0) {
              Button('阅读相关报道')
                .type(ButtonType.Capsule)
                .backgroundColor(this.palette.grouped)
                .fontColor(this.palette.ink)
                .fontSize(13)
                .height(44)
                .layoutWeight(1)
                .onClick(() => {
                  this.exhibitionSheetOpen = false;
                  this.onOpenArticle(this.store.articles[0].id);
                })
            }
          }
          .width('100%')
        }
      }
      .width('100%')
      .padding({
        left: Math.max(20, ART_VENN_ADAPTIVE.sideMarginVp),
        right: Math.max(20, ART_VENN_ADAPTIVE.sideMarginVp),
        top: 12,
        bottom: Math.max(32, ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 24)
      })
    }
    .edgeEffect(EdgeEffect.Spring)
    .scrollBar(BarState.Off)
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }

  build() {
    Column() {
      if (this.store.articlesLoading && this.store.articles.length === 0) {
        Column({ space: 10 }) {
          LoadingProgress().width(26).height(26).color(this.palette.seal)
          Text('正在载入资讯…').fontSize(14).fontColor(this.palette.inkThird)
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.articlesError.length > 0 && this.store.articles.length === 0) {
        Column() {
          HdsEmptyStateView({
            symbol: $r('sys.symbol.exclamationmark_circle'),
            headline: '资讯暂不可用',
            body: this.store.articlesError,
            primaryActionLabel: '重试',
            secondaryActionLabel: this.onEnableQaShowcase !== undefined ? '载入全量模拟内容' : '',
            isDark: this.isDark,
            onPrimaryAction: () => {
              this.store.loadArticles(true);
            },
            onSecondaryAction: () => {
              if (this.onEnableQaShowcase !== undefined) {
                this.onEnableQaShowcase();
              }
            }
          })
        }
        .padding({ left: 20, right: 20, bottom: ART_VENN_WINDOW_INSETS.floatingTabClearanceVp })
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.articles.length === 0) {
        Column() {
          HdsEmptyStateView({
            symbol: $r('sys.symbol.doc_plaintext'),
            headline: '暂无已发布的资讯',
            body: '编辑部审核发布后的资讯与研究专论将呈现在此。',
            isDark: this.isDark
          })
        }
        .padding({ left: 20, right: 20, bottom: ART_VENN_WINDOW_INSETS.floatingTabClearanceVp })
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else {
        if (this.store.articlesError.length > 0) {
          Row({ space: 8 }) {
            Text(this.store.articlesError)
              .fontSize(12)
              .fontColor(this.palette.seal)
              .layoutWeight(1)
            Text('重试')
              .fontSize(12)
              .fontWeight(FontWeight.Medium)
              .fontColor(this.palette.seal)
              .padding({ left: 8, top: 4, bottom: 4 })
              .onClick(() => {
                this.store.loadArticles(false);
              })
          }
          .width('100%')
          .constraintSize({ maxWidth: 960 })
          .padding({
            left: Math.max(
              ART_VENN_ADAPTIVE.sideMarginVp,
              ART_VENN_ADAPTIVE.useVerticalTabRail ? 0 : ART_VENN_WINDOW_INSETS.leftVp
            ),
            right: Math.max(ART_VENN_ADAPTIVE.sideMarginVp, ART_VENN_WINDOW_INSETS.rightVp),
            top: ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 4,
            bottom: 4
          })
        }

        List({ space: 16 }) {
          ForEach(this.store.articles.slice(), (item: ArticleSummary, idx: number) => {
            ListItem() {
              Column({ space: 16 }) {
                if (this.isLeadStory(idx)) {
                  Column() {
                    this.LeadCardView(item)
                  }
                  .padding({ top: idx === 0 && this.store.articlesError.length === 0 ? ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 4 : 0 })
                } else {
                  Column() {
                    this.StoryCardView(item)
                  }
                  .padding({ top: idx === 0 && this.store.articlesError.length === 0 ? ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 4 : 0 })
                }

                // Directly below Card 0 sits the horizontal QA showcase ExhibitionShelf (`展览`) strictly in Debug QA mode
                if (this.qaShowcaseEnabled && idx === 0 && this.store.presentationFilter !== 'academic') {
                  this.ExhibitionShelfSection()
                }
              }
              .width('100%')
            }
          }, (item: ArticleSummary) => `art_${item.id}`)

          if (this.store.hasMoreArticles()) {
            ListItem() {
              Row() {
                Button(this.store.articlesLoading ? '载入中…' : '继续加载')
                  .type(ButtonType.Capsule)
                  .backgroundColor(this.palette.grouped)
                  .fontColor(this.palette.ink)
                  .height(40)
                  .enabled(!this.store.articlesLoading)
                  .onClick(() => {
                    this.store.loadArticles(false);
                  })
              }
              .width('100%')
              .justifyContent(FlexAlign.Center)
              .padding({ top: 6, bottom: 12 })
            }
          }

          ListItem() {
            Row().width('100%').height(ART_VENN_WINDOW_INSETS.floatingTabClearanceVp)
          }
        }
        .padding({
          left: Math.max(
            ART_VENN_ADAPTIVE.sideMarginVp,
            ART_VENN_ADAPTIVE.useVerticalTabRail ? 0 : ART_VENN_WINDOW_INSETS.leftVp
          ),
          right: Math.max(ART_VENN_ADAPTIVE.sideMarginVp, ART_VENN_WINDOW_INSETS.rightVp)
        })
        .edgeEffect(EdgeEffect.Spring)
        .scrollBar(BarState.Off)
        .width('100%')
        .constraintSize({ maxWidth: 960 })
        .layoutWeight(1)
      }
    }
    .width('100%')
    .height('100%')
    .alignItems(HorizontalAlign.Center)
    .onAreaChange((_oldArea: Area, newArea: Area) => {
      const w = Number(newArea.width);
      if (Number.isFinite(w) && w > 180 && Math.abs(w - this.measuredWidthVp) >= 1) {
        this.measuredWidthVp = w;
      }
    })
    .bindSheet($$this.exhibitionSheetOpen, this.ExhibitionFactsSheet(), {
      detents: [SheetSize.MEDIUM, SheetSize.LARGE],
      preferType: ART_VENN_ADAPTIVE.sheetPreferType,
      enableHoverMode: true,
      hoverModeArea: HoverModeAreaType.BOTTOM_SCREEN,
      dragBar: true,
      title: { title: '展讯档案' },
      backgroundColor: this.palette.paper,
      onDisappear: () => {
        this.exhibitionSheetOpen = false;
      }
    })
  }
}

/**
 * Pure HarmonyOS 6 HDS `近闻 › 专题` Journal / Book-Cover `PaperCard`s (Section G.4 / ArtVenn v0.3):
 * - Left book-proportioned cover (`118×164vp` on latest Card 0 with `22fp` Song title & 4-line abstract;
 *   `94×130vp` on others with `19fp` Song title & 2-line abstract; `8vp` radius + subtle book-edge border).
 * - Right literary column: seal-red `栏目 · 期号` eyebrow, Song title, abstract, and member count.
 */
@ComponentV2
export struct CollectionsListView {
  @Param @Require store: NewsStore;
  @Param isDark: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param resolveMediaUrl: (rawSrc: string) => string = (s: string) => s;
  @Param onOpenCollection: (collectionId: string) => void = () => {};
  @Param onEnableQaShowcase: (() => void) | undefined = undefined;

  @Local private measuredWidthVp: number = 0;

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Computed
  get collectionLaneCount(): number {
    const w = this.measuredWidthVp > 180 ? this.measuredWidthVp : ART_VENN_ADAPTIVE.contentWidthVp;
    return w >= 560 ? 2 : 1;
  }

  @Builder
  BookCoverView(col: ArticleCollectionSummary, widthVp: number, heightVp: number) {
    Stack({ alignContent: Alignment.TopStart }) {
      if (col.cover !== null && this.resolveMediaUrl(col.cover.src).length > 0) {
        Image(this.resolveMediaUrl(col.cover.src))
          .width(widthVp)
          .height(heightVp)
          .objectFit(ImageFit.Cover)
          .backgroundColor(this.palette.mat)
      } else if (this.qaShowcaseEnabled && col.cover !== null) {
        ArtVennArtworkPlate({
          itemId: col.id,
          mediaId: col.cover.id,
          title: col.title,
          subtitle: col.category ?? '专题',
          isDark: this.isDark,
          allowQaShowcase: this.qaShowcaseEnabled
        })
          .width(widthVp)
          .height(heightVp)
      } else {
        Column({ space: 6 }) {
          Text(col.category ?? '专题')
            .fontSize(10)
            .fontColor(this.palette.seal)
          Text(col.title)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(14)
            .lineHeight(19)
            .fontColor(this.palette.ink)
            .maxLines(4)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
        }
        .width(widthVp)
        .height(heightVp)
        .padding({ left: 12, right: 10, top: 14, bottom: 12 })
        .alignItems(HorizontalAlign.Start)
        .justifyContent(FlexAlign.SpaceBetween)
        .backgroundColor(this.palette.grouped)
      }

      // Book-binding subtle spine line on left edge
      Column()
        .width(4)
        .height(heightVp)
        .backgroundColor('#22000000')
    }
    .width(widthVp)
    .height(heightVp)
    .borderRadius(8)
    .clip(true)
    .border({ width: 0.6, color: this.palette.borderRule })
  }

  build() {
    Column() {
      if (this.store.collectionsLoading && this.store.collections.length === 0) {
        Column({ space: 10 }) {
          LoadingProgress().width(26).height(26).color(this.palette.seal)
          Text('正在载入专题…').fontSize(14).fontColor(this.palette.inkThird)
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.collectionsError.length > 0 && this.store.collections.length === 0) {
        Column() {
          HdsEmptyStateView({
            symbol: $r('sys.symbol.exclamationmark_circle'),
            headline: '专题暂不可用',
            body: this.store.collectionsError,
            primaryActionLabel: '重试',
            secondaryActionLabel: this.onEnableQaShowcase !== undefined ? '载入全量模拟内容' : '',
            isDark: this.isDark,
            onPrimaryAction: () => {
              this.store.loadCollections(true);
            },
            onSecondaryAction: () => {
              if (this.onEnableQaShowcase !== undefined) {
                this.onEnableQaShowcase();
              }
            }
          })
        }
        .padding({ left: 20, right: 20, bottom: ART_VENN_WINDOW_INSETS.floatingTabClearanceVp })
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.collections.length === 0) {
        Column() {
          HdsEmptyStateView({
            symbol: $r('sys.symbol.book_pages'),
            headline: '暂无已发布的专题',
            body: '成辑发布的专题汇编与关联碑帖将在此呈现。',
            isDark: this.isDark
          })
        }
        .padding({ left: 20, right: 20, bottom: ART_VENN_WINDOW_INSETS.floatingTabClearanceVp })
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else {
        if (this.store.collectionsError.length > 0) {
          Row({ space: 8 }) {
            Text(this.store.collectionsError)
              .fontSize(12)
              .fontColor(this.palette.seal)
              .layoutWeight(1)
            Text('重试')
              .fontSize(12)
              .fontWeight(FontWeight.Medium)
              .fontColor(this.palette.seal)
              .padding({ left: 8, top: 4, bottom: 4 })
              .onClick(() => {
                this.store.loadCollections(false);
              })
          }
          .width('100%')
          .padding({
            left: Math.max(
              ART_VENN_ADAPTIVE.sideMarginVp,
              ART_VENN_ADAPTIVE.useVerticalTabRail ? 0 : ART_VENN_WINDOW_INSETS.leftVp
            ),
            right: Math.max(ART_VENN_ADAPTIVE.sideMarginVp, ART_VENN_WINDOW_INSETS.rightVp),
            top: ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 4,
            bottom: 4
          })
        }

        List({ space: 16 }) {
          ForEach(this.store.collections.slice(), (col: ArticleCollectionSummary, idx: number) => {
            ListItem() {
              Row({ space: 14 }) {
                this.BookCoverView(
                  col,
                  this.collectionLaneCount > 1 ? 92 : (idx === 0 ? 118 : 94),
                  this.collectionLaneCount > 1 ? 128 : (idx === 0 ? 164 : 130)
                )

                Column({ space: 8 }) {
                  Text(
                    [col.category ?? '专题汇编', col.issue ?? '']
                      .filter((s: string) => s.length > 0)
                      .join(' · ')
                  )
                    .fontSize(12)
                    .fontWeight(FontWeight.Medium)
                    .fontColor(this.palette.seal)
                    .width('100%')

                  Text(col.title)
                    .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                    .fontSize(this.collectionLaneCount > 1 ? 18 : (idx === 0 ? 22 : 19))
                    .lineHeight(this.collectionLaneCount > 1 ? 25 : (idx === 0 ? 30 : 26))
                    .fontColor(this.palette.ink)
                    .maxLines(2)
                    .textOverflow({ overflow: TextOverflow.Ellipsis })
                    .width('100%')

                  if (col.summary !== null && col.summary.length > 0) {
                    Text(col.summary)
                      .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                      .fontSize(14)
                      .lineHeight(21)
                      .fontColor(this.palette.inkSecond)
                      .maxLines(this.collectionLaneCount > 1 ? 2 : (idx === 0 ? 4 : 2))
                      .textOverflow({ overflow: TextOverflow.Ellipsis })
                      .width('100%')
                  }

                  Row() {
                    Text(`收录 ${col.memberTotal} 篇目`)
                      .fontSize(12)
                      .fontColor(this.palette.inkThird)
                      .layoutWeight(1)
                    Text('展读 ›')
                      .fontSize(12)
                      .fontColor(this.palette.seal)
                  }
                  .width('100%')
                }
                .layoutWeight(1)
                .alignItems(HorizontalAlign.Start)
              }
              .width('100%')
              .padding(16)
              .borderRadius(HDS_CARD_RADIUS_VP)
              .backgroundColor(this.palette.raised)
              .border({ width: 0.6, color: this.palette.borderRule })
              .margin({ top: idx < this.collectionLaneCount && this.store.collectionsError.length === 0 ? ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 4 : 0 })
              .alignItems(VerticalAlign.Top)
              .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.98 })
              .onClick(() => {
                ArtVennHaptics.trigger('selection_tick');
                this.onOpenCollection(col.id);
              })
            }
          }, (col: ArticleCollectionSummary) => `col_${col.id}_${this.collectionLaneCount}`)

          if (this.store.hasMoreCollections()) {
            ListItem() {
              Row() {
                Button(this.store.collectionsLoading ? '载入中…' : '继续加载')
                  .type(ButtonType.Capsule)
                  .backgroundColor(this.palette.grouped)
                  .fontColor(this.palette.ink)
                  .height(40)
                  .enabled(!this.store.collectionsLoading)
                  .onClick(() => {
                    this.store.loadCollections(false);
                  })
              }
              .width('100%')
              .justifyContent(FlexAlign.Center)
              .padding({ top: 6, bottom: 12 })
            }
          }

          ListItem() {
            Row().width('100%').height(ART_VENN_WINDOW_INSETS.floatingTabClearanceVp)
          }
        }
        .lanes(this.collectionLaneCount, 14)
        .padding({
          left: Math.max(
            ART_VENN_ADAPTIVE.sideMarginVp,
            ART_VENN_ADAPTIVE.useVerticalTabRail ? 0 : ART_VENN_WINDOW_INSETS.leftVp
          ),
          right: Math.max(ART_VENN_ADAPTIVE.sideMarginVp, ART_VENN_WINDOW_INSETS.rightVp)
        })
        .edgeEffect(EdgeEffect.Spring)
        .scrollBar(BarState.Off)
        .width('100%')
        .layoutWeight(1)
      }
    }
    .width('100%')
    .height('100%')
    .onAreaChange((_oldArea: Area, newArea: Area) => {
      const w = Number(newArea.width);
      if (Number.isFinite(w) && w > 180 && Math.abs(w - this.measuredWidthVp) >= 1) {
        this.measuredWidthVp = w;
      }
    })
  }
}
