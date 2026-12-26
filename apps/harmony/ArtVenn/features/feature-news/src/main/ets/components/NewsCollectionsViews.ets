import {
  ArtVennArtworkPlate,
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HARMONY_TYPOGRAPHY,
  HDS_CARD_RADIUS_VP,
  HDS_FLOATING_TAB_CLEARANCE_VP,
  HDS_INNER_RADIUS_VP,
  HarmonyPalette,
  HdsEmptyStateView,
  HdsSegmentControl,
  HdsSegmentOption,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import {
  ArticleCollectionSummary,
  ArticleSummary
} from '@artvenn/core-model';
import { NewsPresentationFilter, NewsStore } from '../state/NewsStore';

const NEWS_FILTER_OPTIONS: ReadonlyArray<HdsSegmentOption> = [
  { id: 'all', label: '全部' },
  { id: 'news', label: '近闻' },
  { id: 'academic', label: '研究' }
];

/**
 * Pure HarmonyOS 6 HDS `近闻` published articles list (`HdsSegmentControl` +
 * 20 vp rounded elevated gallery cards + `HdsEmptyStateView` + `EdgeEffect.Spring`).
 */
@ComponentV2
export struct NewsArticlesListView {
  @Param @Require store: NewsStore;
  @Param isDark: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param resolveMediaUrl: (rawSrc: string) => string = (s: string) => s;
  @Param onOpenArticle: (articleId: string) => void = () => {};
  @Param onEnableQaShowcase: (() => void) | undefined = undefined;

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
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

  build() {
    Column() {
      Column() {
        HdsSegmentControl({
          options: NEWS_FILTER_OPTIONS,
          selectedId: this.store.presentationFilter,
          isDark: this.isDark,
          onSelect: (id: string) => {
            this.store.setPresentationFilter(id as NewsPresentationFilter);
          }
        })
      }
      .width('100%')
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, bottom: 12 })

      if (this.store.articlesLoading && this.store.articles.length === 0) {
        Column({ space: 10 }) {
          LoadingProgress().width(26).height(26).color(this.palette.seal)
          Text('正在载入近闻…').fontSize(14).fontColor(this.palette.inkThird)
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.articlesError.length > 0 && this.store.articles.length === 0) {
        Column() {
          HdsEmptyStateView({
            symbol: $r('sys.symbol.exclamationmark_circle'),
            headline: '近闻暂不可用',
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
        .padding({ left: 20, right: 20, bottom: HDS_FLOATING_TAB_CLEARANCE_VP })
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.articles.length === 0) {
        Column() {
          HdsEmptyStateView({
            symbol: $r('sys.symbol.doc_plaintext'),
            headline: '暂无已发布的文章',
            body: '编辑部审核发布后的近闻与研究专论将呈现在此。',
            isDark: this.isDark
          })
        }
        .padding({ left: 20, right: 20, bottom: HDS_FLOATING_TAB_CLEARANCE_VP })
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else {
        List({ space: 14 }) {
          ForEach(this.store.articles.slice(), (item: ArticleSummary) => {
            ListItem() {
              Column({ space: 10 }) {
                if (this.coverSrcOf(item).length > 0) {
                  Image(this.coverSrcOf(item))
                    .width('100%')
                    .aspectRatio(16 / 10)
                    .objectFit(ImageFit.Cover)
                    .borderRadius(HDS_INNER_RADIUS_VP)
                    .backgroundColor(this.palette.mat)
                } else if (this.qaShowcaseEnabled && (item.cover !== null || (item.managedCover !== undefined && item.managedCover !== null))) {
                  Column() {
                    ArtVennArtworkPlate({
                      itemId: item.id,
                      mediaId: this.coverMediaIdOf(item),
                      title: item.title,
                      subtitle: item.section ?? '',
                      isDark: this.isDark,
                      allowQaShowcase: this.qaShowcaseEnabled
                    })
                  }
                  .width('100%')
                  .aspectRatio(16 / 10)
                  .borderRadius(HDS_INNER_RADIUS_VP)
                  .clip(true)
                }

                Row({ space: 8 }) {
                  Text(item.presentation === 'academic' ? '研究' : '近闻')
                    .fontSize(11)
                    .fontWeight(FontWeight.Medium)
                    .fontColor(this.palette.seal)
                    .padding({ left: 7, right: 7, top: 2, bottom: 2 })
                    .borderRadius(HARMONY_RADII.sealStampVp)
                    .backgroundColor(this.palette.sealWash)
                  if (item.section !== null) {
                    Text(item.section).fontSize(12).fontColor(this.palette.inkThird)
                  }
                  if (item.issue !== null) {
                    Text(item.issue).fontSize(12).fontColor(this.palette.inkThird)
                  }
                }
                .width('100%')

                Text(item.title)
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(HARMONY_TYPOGRAPHY.feedTitleFp)
                  .lineHeight(32)
                  .fontColor(this.palette.ink)
                  .width('100%')

                if (item.summary !== null) {
                  Text(item.summary)
                    .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                    .fontSize(HARMONY_TYPOGRAPHY.feedExcerptFp)
                    .lineHeight(24)
                    .fontColor(this.palette.inkSecond)
                    .maxLines(3)
                    .textOverflow({ overflow: TextOverflow.Ellipsis })
                    .width('100%')
                }

                Row() {
                  Text(`${item.byline} · ${item.publishedAt.slice(0, 10)}`)
                    .fontSize(12)
                    .fontColor(this.palette.inkThird)
                    .layoutWeight(1)
                  SymbolGlyph($r('sys.symbol.chevron_right'))
                    .fontSize(13)
                    .fontColor([this.palette.inkThird])
                }
                .width('100%')
              }
              .width('100%')
              .padding(16)
              .borderRadius(HDS_CARD_RADIUS_VP)
              .backgroundColor(this.palette.raised)
              .border({ width: 0.5, color: this.palette.borderRule })
              .shadow(this.isDark ? undefined : ShadowStyle.OUTER_DEFAULT_XS)
              .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.98 })
              .onClick(() => {
                ArtVennHaptics.trigger('selection_tick');
                this.onOpenArticle(item.id);
              })
            }
          }, (item: ArticleSummary) => `art_${item.id}`)

          if (this.store.hasMoreArticles()) {
            ListItem() {
              Row() {
                Button(this.store.articlesLoading ? '载入中…' : '继续加载')
                  .type(ButtonType.Capsule)
                  .backgroundColor(this.palette.slot)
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
        }
        .padding({
          left: HARMONY_SPACING.sideMarginVp,
          right: HARMONY_SPACING.sideMarginVp,
          bottom: HDS_FLOATING_TAB_CLEARANCE_VP
        })
        .edgeEffect(EdgeEffect.Spring)
        .scrollBar(BarState.Off)
        .width('100%')
        .layoutWeight(1)
      }
    }
    .width('100%')
    .height('100%')
  }
}

/**
 * Pure HarmonyOS 6 HDS `专题` published collections list.
 */
@ComponentV2
export struct CollectionsListView {
  @Param @Require store: NewsStore;
  @Param isDark: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param resolveMediaUrl: (rawSrc: string) => string = (s: string) => s;
  @Param onOpenCollection: (collectionId: string) => void = () => {};
  @Param onEnableQaShowcase: (() => void) | undefined = undefined;

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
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
        .padding({ left: 20, right: 20, bottom: HDS_FLOATING_TAB_CLEARANCE_VP })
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
        .padding({ left: 20, right: 20, bottom: HDS_FLOATING_TAB_CLEARANCE_VP })
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else {
        List({ space: 14 }) {
          ForEach(this.store.collections.slice(), (col: ArticleCollectionSummary) => {
            ListItem() {
              Column({ space: 10 }) {
                if (col.cover !== null && this.resolveMediaUrl(col.cover.src).length > 0) {
                  Image(this.resolveMediaUrl(col.cover.src))
                    .width('100%')
                    .aspectRatio(16 / 9)
                    .objectFit(ImageFit.Cover)
                    .borderRadius(HDS_INNER_RADIUS_VP)
                    .backgroundColor(this.palette.mat)
                } else if (this.qaShowcaseEnabled && col.cover !== null) {
                  Column() {
                    ArtVennArtworkPlate({
                      itemId: col.id,
                      mediaId: col.cover.id,
                      title: col.title,
                      subtitle: col.category ?? '',
                      isDark: this.isDark,
                      allowQaShowcase: this.qaShowcaseEnabled
                    })
                  }
                  .width('100%')
                  .aspectRatio(16 / 9)
                  .borderRadius(HDS_INNER_RADIUS_VP)
                  .clip(true)
                }

                Row({ space: 8 }) {
                  if (col.category !== null) {
                    Text(col.category)
                      .fontSize(11)
                      .fontWeight(FontWeight.Medium)
                      .fontColor(this.palette.seal)
                      .padding({ left: 7, right: 7, top: 2, bottom: 2 })
                      .borderRadius(HARMONY_RADII.sealStampVp)
                      .backgroundColor(this.palette.sealWash)
                  }
                  if (col.issue !== null) {
                    Text(col.issue).fontSize(12).fontColor(this.palette.inkThird)
                  }
                  Blank()
                  Text(`${col.memberTotal} 篇目`).fontSize(12).fontColor(this.palette.inkThird)
                }
                .width('100%')

                Text(col.title)
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(HARMONY_TYPOGRAPHY.feedTitleFp)
                  .lineHeight(32)
                  .fontColor(this.palette.ink)
                  .width('100%')

                if (col.summary !== null) {
                  Text(col.summary)
                    .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                    .fontSize(HARMONY_TYPOGRAPHY.feedExcerptFp)
                    .lineHeight(24)
                    .fontColor(this.palette.inkSecond)
                    .maxLines(3)
                    .textOverflow({ overflow: TextOverflow.Ellipsis })
                    .width('100%')
                }
              }
              .width('100%')
              .padding(16)
              .borderRadius(HDS_CARD_RADIUS_VP)
              .backgroundColor(this.palette.raised)
              .border({ width: 0.5, color: this.palette.borderRule })
              .shadow(this.isDark ? undefined : ShadowStyle.OUTER_DEFAULT_XS)
              .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.98 })
              .onClick(() => {
                ArtVennHaptics.trigger('selection_tick');
                this.onOpenCollection(col.id);
              })
            }
          }, (col: ArticleCollectionSummary) => `col_${col.id}`)

          if (this.store.hasMoreCollections()) {
            ListItem() {
              Row() {
                Button(this.store.collectionsLoading ? '载入中…' : '继续加载')
                  .type(ButtonType.Capsule)
                  .backgroundColor(this.palette.slot)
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
        }
        .padding({
          left: HARMONY_SPACING.sideMarginVp,
          right: HARMONY_SPACING.sideMarginVp,
          bottom: HDS_FLOATING_TAB_CLEARANCE_VP
        })
        .edgeEffect(EdgeEffect.Spring)
        .scrollBar(BarState.Off)
        .width('100%')
        .layoutWeight(1)
      }
    }
    .width('100%')
    .height('100%')
  }
}
