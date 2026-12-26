import {
  ArtVennArtworkPlate,
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HARMONY_TYPOGRAPHY,
  HDS_INNER_RADIUS_VP,
  HarmonyPalette,
  HdsCircularIconButton,
  HdsEmptyStateView,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import { ArticleDetail } from '@artvenn/core-model';
import { ColophonScrollView, ColophonStore } from '@artvenn/feature-colophon';
import { NewsStore } from '../state/NewsStore';
import { BlockNoteReaderView } from './BlockNoteReaderView';

/**
 * Pure HarmonyOS 6 HDS Editorial Article Reader (`HdsCircularIconButton` top bar,
 * native `SymbolGlyph`, `EdgeEffect.Spring`, `FolderStack` half-fold hover posture,
 * and live `ColophonScrollView` bindSheet).
 */
@ComponentV2
export struct ArticleReaderScreen {
  @Param @Require store: NewsStore;
  @Param colophonStore: ColophonStore | undefined = undefined;
  @Param isCalligraphyMode: boolean = true;
  @Param isSignedIn: boolean = false;
  @Param isDark: boolean = false;
  @Param isHalfFolded: boolean = false;
  @Param reduceMotion: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param resolveMediaUrl: (rawSrc: string) => string = (s: string) => s;
  @Param onBack: () => void = () => {};
  @Param onOpenUrl: (url: string) => void = () => {};
  @Param onOpenCatalog: (catalogId: string, titleHint: string) => void = () => {};
  @Param onOpenColophon: (articleId: string, title: string) => void = () => {};
  @Param onOpenAuthor: (authorId: string) => void = () => {};
  @Param onRequireSignIn: () => void = () => {};
  @Param onReportComment: (commentId: string) => void = () => {};

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  private coverSrcOf(article: ArticleDetail): string {
    if (article.managedCover !== undefined && article.managedCover !== null) {
      return this.resolveMediaUrl(article.managedCover.src);
    }
    if (article.cover !== null) {
      return this.resolveMediaUrl(article.cover.src);
    }
    return '';
  }

  private coverMediaIdOf(article: ArticleDetail): string {
    if (article.managedCover !== undefined && article.managedCover !== null) {
      return article.managedCover.id;
    }
    if (article.cover !== null) {
      return article.cover.id;
    }
    return '';
  }

  @Builder
  ColophonSheetBuilder() {
    if (this.colophonStore !== undefined) {
      Scroll() {
        ColophonScrollView({
          store: this.colophonStore,
          isCalligraphyMode: this.isCalligraphyMode,
          isSignedIn: this.isSignedIn,
          isDark: this.isDark,
          resolveMediaUrl: (rawSrc: string) => this.resolveMediaUrl(rawSrc),
          onRequestSignIn: this.onRequireSignIn,
          onOpenAuthor: (authorId: string) => {
            this.store.articleColophonOpen = false;
            this.onOpenAuthor(authorId);
          },
          onReportComment: this.onReportComment
        })
      }
      .edgeEffect(EdgeEffect.Spring)
      .width('100%')
      .height('100%')
    }
  }

  build() {
    Column() {
      // HDS Top navigation bar
      Row({ space: 10 }) {
        HdsCircularIconButton({
          symbol: $r('sys.symbol.chevron_left'),
          label: '返回上一页',
          isDark: this.isDark,
          onTap: () => {
            this.onBack();
          }
        })

        Text(
          this.store.activeArticle?.section ??
          (this.store.activeArticle?.presentation === 'academic' ? '学刊 · 研究' : '近闻')
        )
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(15)
          .fontColor(this.palette.inkSecond)
          .layoutWeight(1)
          .textAlign(TextAlign.Center)
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })

        Row({ space: 5 }) {
          SymbolGlyph($r('sys.symbol.ellipsis_message'))
            .fontSize(14)
            .fontColor([this.palette.seal])
          Text(this.isCalligraphyMode ? '题跋' : '评论')
            .fontSize(13)
            .fontWeight(FontWeight.Medium)
            .fontColor(this.palette.seal)
        }
        .height(36)
        .padding({ left: 12, right: 12 })
        .borderRadius(HARMONY_RADII.capsuleVp)
        .backgroundColor(this.palette.sealWash)
        .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.96 })
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          if (this.store.activeArticle !== undefined) {
            this.onOpenColophon(this.store.activeArticle.id, this.store.activeArticle.title);
          } else if (this.store.activeArticleId.length > 0) {
            this.onOpenColophon(this.store.activeArticleId, '');
          }
          this.store.articleColophonOpen = true;
        })
      }
      .width('100%')
      .padding({ left: 14, right: 14, top: 10, bottom: 10 })

      if (this.store.articleDetailLoading && this.store.activeArticle === undefined) {
        Column({ space: 10 }) {
          LoadingProgress().width(28).height(28).color(this.palette.seal)
          Text('正在展阅文章…')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(15)
            .fontColor(this.palette.inkThird)
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.articleDetailError.length > 0 && this.store.activeArticle === undefined) {
        Column() {
          HdsEmptyStateView({
            symbol: $r('sys.symbol.exclamationmark_circle'),
            headline: '文章暂不可展阅',
            body: this.store.articleDetailError,
            primaryActionLabel: '重试',
            isDark: this.isDark,
            onPrimaryAction: () => {
              this.store.openArticle(this.store.activeArticleId, this.store.articleColophonOpen);
            }
          })
        }
        .padding(24)
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.activeArticle !== undefined) {
        if (this.isHalfFolded) {
          FolderStack({ upperItems: ['articleCoverStage'] }) {
            Column({ space: 10 }) {
              Text(this.store.activeArticle.title)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(22)
                .lineHeight(30)
                .fontColor(this.palette.ink)
                .maxLines(2)
                .textOverflow({ overflow: TextOverflow.Ellipsis })
                .width('100%')
              if (this.coverSrcOf(this.store.activeArticle).length > 0) {
                Image(this.coverSrcOf(this.store.activeArticle))
                  .width('100%')
                  .layoutWeight(1)
                  .borderRadius(HDS_INNER_RADIUS_VP)
                  .objectFit(ImageFit.Contain)
                  .backgroundColor(this.palette.mat)
              } else if (this.qaShowcaseEnabled && this.coverMediaIdOf(this.store.activeArticle).length > 0) {
                Column() {
                  ArtVennArtworkPlate({
                    itemId: this.store.activeArticle.id,
                    mediaId: this.coverMediaIdOf(this.store.activeArticle),
                    title: this.store.activeArticle.title,
                    subtitle: this.store.activeArticle.section ?? '',
                    isDark: this.isDark,
                    allowQaShowcase: this.qaShowcaseEnabled
                  })
                }
                .width('100%')
                .layoutWeight(1)
                .borderRadius(HDS_INNER_RADIUS_VP)
                .clip(true)
              }
            }
            .id('articleCoverStage')
            .width('100%')
            .height('100%')
            .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 8, bottom: 8 })

            Scroll() {
              Column({ space: 14 }) {
                Row({ space: 10 }) {
                  Text(this.store.activeArticle.byline).fontSize(13).fontColor(this.palette.inkSecond)
                  Text('·').fontSize(12).fontColor(this.palette.inkThird)
                  Text(this.store.activeArticle.publishedAt.slice(0, 10)).fontSize(12).fontColor(this.palette.inkThird)
                }
                .width('100%')

                BlockNoteReaderView({
                  article: this.store.activeArticle,
                  isDark: this.isDark,
                  qaShowcaseEnabled: this.qaShowcaseEnabled,
                  resolveMediaUrl: this.resolveMediaUrl,
                  onOpenUrl: this.onOpenUrl,
                  onOpenCatalog: this.onOpenCatalog
                })
              }
              .width('100%')
              .constraintSize({ maxWidth: HARMONY_SPACING.readingContainerMaxVp })
              .padding({
                left: HARMONY_SPACING.sideMarginVp + 2,
                right: HARMONY_SPACING.sideMarginVp + 2,
                top: 12,
                bottom: 40
              })
            }
            .edgeEffect(EdgeEffect.Spring)
            .width('100%')
            .height('100%')
            .align(Alignment.Top)
          }
          .enableAnimation(!this.reduceMotion)
          .autoHalfFold(true)
          .width('100%')
          .layoutWeight(1)
        } else {
          Scroll() {
            Column({ space: 16 }) {
              Row({ space: 8 }) {
                Text(this.store.activeArticle.presentation === 'academic' ? '研究专论' : '编辑部近闻')
                  .fontSize(11)
                  .fontWeight(FontWeight.Medium)
                  .fontColor(this.palette.seal)
                  .padding({ left: 8, right: 8, top: 3, bottom: 3 })
                  .borderRadius(HARMONY_RADII.sealStampVp)
                  .backgroundColor(this.palette.sealWash)
                if (this.store.activeArticle.issue !== null) {
                  Text(this.store.activeArticle.issue).fontSize(12).fontColor(this.palette.inkThird)
                }
              }
              .width('100%')

              Text(this.store.activeArticle.title)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(HARMONY_TYPOGRAPHY.pageTitleFp)
                .lineHeight(38)
                .fontColor(this.palette.ink)
                .width('100%')

              if (this.store.activeArticle.subtitle !== null) {
                Text(this.store.activeArticle.subtitle)
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(17)
                  .lineHeight(26)
                  .fontColor(this.palette.inkSecond)
                  .width('100%')
              }

              Row({ space: 10 }) {
                Text(this.store.activeArticle.byline)
                  .fontSize(13)
                  .fontColor(this.palette.inkSecond)
                Text('·').fontSize(12).fontColor(this.palette.inkThird)
                Text(this.store.activeArticle.publishedAt.slice(0, 10))
                  .fontSize(12)
                  .fontColor(this.palette.inkThird)
              }
              .width('100%')
              .padding({ bottom: 10 })
              .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })

              if (this.coverSrcOf(this.store.activeArticle).length > 0) {
                Image(this.coverSrcOf(this.store.activeArticle))
                  .width('100%')
                  .aspectRatio(16 / 10)
                  .borderRadius(HDS_INNER_RADIUS_VP)
                  .objectFit(ImageFit.Cover)
                  .backgroundColor(this.palette.mat)
              } else if (this.qaShowcaseEnabled && this.coverMediaIdOf(this.store.activeArticle).length > 0) {
                Column() {
                  ArtVennArtworkPlate({
                    itemId: this.store.activeArticle.id,
                    mediaId: this.coverMediaIdOf(this.store.activeArticle),
                    title: this.store.activeArticle.title,
                    subtitle: this.store.activeArticle.section ?? '',
                    isDark: this.isDark,
                    allowQaShowcase: this.qaShowcaseEnabled
                  })
                }
                .width('100%')
                .aspectRatio(16 / 10)
                .borderRadius(HDS_INNER_RADIUS_VP)
                .clip(true)
              }

              BlockNoteReaderView({
                article: this.store.activeArticle,
                isDark: this.isDark,
                qaShowcaseEnabled: this.qaShowcaseEnabled,
                resolveMediaUrl: this.resolveMediaUrl,
                onOpenUrl: this.onOpenUrl,
                onOpenCatalog: this.onOpenCatalog
              })
            }
            .width('100%')
            .constraintSize({ maxWidth: HARMONY_SPACING.readingContainerMaxVp })
            .padding({
              left: HARMONY_SPACING.sideMarginVp + 2,
              right: HARMONY_SPACING.sideMarginVp + 2,
              top: 16,
              bottom: 48
            })
          }
          .edgeEffect(EdgeEffect.Spring)
          .scrollBar(BarState.Off)
          .width('100%')
          .layoutWeight(1)
          .align(Alignment.Top)
        }
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
    .bindSheet($$this.store.articleColophonOpen, this.ColophonSheetBuilder(), {
      detents: [SheetSize.MEDIUM, SheetSize.LARGE],
      title: { title: this.isCalligraphyMode ? '文章题跋' : '文章评论' },
      backgroundColor: this.palette.paper,
      dragBar: true,
      onDisappear: () => {
        this.store.articleColophonOpen = false;
      }
    })
  }
}
