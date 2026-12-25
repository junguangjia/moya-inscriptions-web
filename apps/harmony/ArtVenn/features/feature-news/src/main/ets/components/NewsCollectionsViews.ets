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
  ArticleCollectionSummary,
  ArticleSummary
} from '@artvenn/core-model';
import { NewsPresentationFilter, NewsStore } from '../state/NewsStore';

/**
 * Cardless, whitespace-separated `近闻` published articles list (`behavior-articles-and-collections`).
 */
@ComponentV2
export struct NewsArticlesListView {
  @Param @Require store: NewsStore;
  @Param isDark: boolean = false;
  @Param resolveMediaUrl: (rawSrc: string) => string = (s: string) => s;
  @Param onOpenArticle: (articleId: string) => void = () => {};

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

  @Builder
  FilterChip(filter: NewsPresentationFilter, label: string) {
    Text(label)
      .fontSize(13)
      .fontColor(this.store.presentationFilter === filter ? this.palette.seal : this.palette.inkSecond)
      .padding({ left: 12, right: 12, top: 6, bottom: 6 })
      .borderRadius(HARMONY_RADII.capsuleVp)
      .backgroundColor(this.store.presentationFilter === filter ? this.palette.sealWash : this.palette.slot)
      .onClick(() => {
        ArtVennHaptics.trigger('selection_tick');
        this.store.setPresentationFilter(filter);
      })
  }

  build() {
    Column() {
      Row({ space: 8 }) {
        this.FilterChip('all', '全部')
        this.FilterChip('news', '近闻')
        this.FilterChip('academic', '研究')
      }
      .width('100%')
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, bottom: 10 })

      if (this.store.articlesLoading && this.store.articles.length === 0) {
        Column({ space: 10 }) {
          LoadingProgress().width(26).height(26).color(this.palette.seal)
          Text('正在载入近闻…').fontSize(14).fontColor(this.palette.inkThird)
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.articlesError.length > 0 && this.store.articles.length === 0) {
        Column({ space: 12 }) {
          Text(this.store.articlesError).fontSize(14).fontColor(this.palette.inkSecond)
          Button('重试')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .height(38)
            .onClick(() => {
              this.store.loadArticles(true);
            })
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.articles.length === 0) {
        Column({ space: 8 }) {
          Text('暂无已发布的文章')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(19)
            .fontColor(this.palette.ink)
          Text('编辑部审核发布后的近闻与专论将呈现在此。')
            .fontSize(13)
            .fontColor(this.palette.inkThird)
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else {
        List() {
          ForEach(this.store.articles.slice(), (item: ArticleSummary) => {
            ListItem() {
              Column({ space: 10 }) {
                if (this.coverSrcOf(item).length > 0) {
                  Image(this.coverSrcOf(item))
                    .width('100%')
                    .aspectRatio(16 / 10)
                    .objectFit(ImageFit.Cover)
                    .backgroundColor(this.palette.mat)
                }

                Row({ space: 8 }) {
                  Text(item.presentation === 'academic' ? '研究' : '近闻')
                    .fontSize(11)
                    .fontColor(this.palette.seal)
                    .padding({ left: 6, right: 6, top: 2, bottom: 2 })
                    .borderRadius(HARMONY_RADII.sealStampVp)
                    .border({ width: 0.6, color: this.palette.seal })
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

                Text(`${item.byline} · ${item.publishedAt.slice(0, 10)}`)
                  .fontSize(12)
                  .fontColor(this.palette.inkThird)
                  .width('100%')
              }
              .width('100%')
              .padding({
                left: HARMONY_SPACING.sideMarginVp,
                right: HARMONY_SPACING.sideMarginVp,
                top: 8,
                bottom: HARMONY_SPACING.postGapVp
              })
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
                  .height(38)
                  .enabled(!this.store.articlesLoading)
                  .onClick(() => {
                    this.store.loadArticles(false);
                  })
              }
              .width('100%')
              .justifyContent(FlexAlign.Center)
              .padding({ top: 6, bottom: 32 })
            }
          }
        }
        .width('100%')
        .layoutWeight(1)
      }
    }
    .width('100%')
    .height('100%')
  }
}

/**
 * Cardless, whitespace-separated `专题` published collections list.
 */
@ComponentV2
export struct CollectionsListView {
  @Param @Require store: NewsStore;
  @Param isDark: boolean = false;
  @Param resolveMediaUrl: (rawSrc: string) => string = (s: string) => s;
  @Param onOpenCollection: (collectionId: string) => void = () => {};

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
        Column({ space: 12 }) {
          Text(this.store.collectionsError).fontSize(14).fontColor(this.palette.inkSecond)
          Button('重试')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .height(38)
            .onClick(() => {
              this.store.loadCollections(true);
            })
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.collections.length === 0) {
        Column({ space: 8 }) {
          Text('暂无已发布的专题')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(19)
            .fontColor(this.palette.ink)
          Text('成辑发布的专题汇编与关联碑帖将在此呈现。')
            .fontSize(13)
            .fontColor(this.palette.inkThird)
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else {
        List() {
          ForEach(this.store.collections.slice(), (col: ArticleCollectionSummary) => {
            ListItem() {
              Column({ space: 10 }) {
                if (col.cover !== null && this.resolveMediaUrl(col.cover.src).length > 0) {
                  Image(this.resolveMediaUrl(col.cover.src))
                    .width('100%')
                    .aspectRatio(16 / 9)
                    .objectFit(ImageFit.Cover)
                    .backgroundColor(this.palette.mat)
                }

                Row({ space: 8 }) {
                  if (col.category !== null) {
                    Text(col.category)
                      .fontSize(11)
                      .fontColor(this.palette.seal)
                      .padding({ left: 6, right: 6, top: 2, bottom: 2 })
                      .borderRadius(HARMONY_RADII.sealStampVp)
                      .border({ width: 0.6, color: this.palette.seal })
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
              .padding({
                left: HARMONY_SPACING.sideMarginVp,
                right: HARMONY_SPACING.sideMarginVp,
                top: 8,
                bottom: HARMONY_SPACING.postGapVp
              })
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
                  .height(38)
                  .enabled(!this.store.collectionsLoading)
                  .onClick(() => {
                    this.store.loadCollections(false);
                  })
              }
              .width('100%')
              .justifyContent(FlexAlign.Center)
              .padding({ top: 6, bottom: 32 })
            }
          }
        }
        .width('100%')
        .layoutWeight(1)
      }
    }
    .width('100%')
    .height('100%')
  }
}
