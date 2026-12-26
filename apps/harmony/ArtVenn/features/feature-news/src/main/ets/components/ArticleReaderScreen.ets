import {
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HARMONY_TYPOGRAPHY,
  HarmonyPalette,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import { ArticleDetail } from '@artvenn/core-model';
import { ColophonScrollView, ColophonStore } from '@artvenn/feature-colophon';
import { NewsStore } from '../state/NewsStore';
import { BlockNoteReaderView } from './BlockNoteReaderView';

/**
 * Full-screen native Editorial Article Reader (`news` & `academic` presentations):
 * - Renders cover, section/issue eyebrow, editorial title, byline, pure-native BlockNote v1 body,
 *   and connects directly to the live `ColophonScrollView` bindSheet (`target_type: 'article'`).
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
      .width('100%')
      .height('100%')
    }
  }

  build() {
    Column() {
      // Top navigation bar: back, section/presentation eyebrow, colophon discussion trigger
      Row({ space: 10 }) {
        Text('←')
          .fontSize(20)
          .fontColor(this.palette.ink)
          .width(44)
          .height(44)
          .textAlign(TextAlign.Center)
          .accessibilityText('返回上一页')
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.onBack();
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

        Text(this.isCalligraphyMode ? '题跋' : '评论')
          .fontSize(13)
          .fontColor(this.palette.seal)
          .padding({ left: 12, right: 12, top: 7, bottom: 7 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.palette.sealWash)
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
      .padding({ left: 10, right: 14, top: 8, bottom: 8 })
      .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })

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
        Column({ space: 12 }) {
          Text(this.store.articleDetailError)
            .fontSize(14)
            .fontColor(this.palette.inkSecond)
          Button('重试')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .height(38)
            .onClick(() => {
              this.store.openArticle(this.store.activeArticleId, this.store.articleColophonOpen);
            })
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.activeArticle !== undefined) {
        if (this.isHalfFolded) {
          // Native HarmonyOS Foldable half-fold hover posture: upper half displays title & cover, lower half scrolls body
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
                  .objectFit(ImageFit.Contain)
                  .backgroundColor(this.palette.mat)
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
            // Issue & presentation badge
            Row({ space: 8 }) {
              Text(this.store.activeArticle.presentation === 'academic' ? '研究专论' : '编辑部近闻')
                .fontSize(11)
                .fontColor(this.palette.seal)
                .padding({ left: 7, right: 7, top: 2, bottom: 2 })
                .borderRadius(HARMONY_RADII.sealStampVp)
                .border({ width: 0.6, color: this.palette.seal })
              if (this.store.activeArticle.issue !== null) {
                Text(this.store.activeArticle.issue).fontSize(12).fontColor(this.palette.inkThird)
              }
            }
            .width('100%')

            // Title & Subtitle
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

            // Byline & Published date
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
            .padding({ bottom: 8 })
            .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })

            // Cover image when present
            if (this.coverSrcOf(this.store.activeArticle).length > 0) {
              Image(this.coverSrcOf(this.store.activeArticle))
                .width('100%')
                .aspectRatio(16 / 10)
                .objectFit(ImageFit.Cover)
                .backgroundColor(this.palette.mat)
            }

            // Pure-native BlockNote v1 / Legacy article body
            BlockNoteReaderView({
              article: this.store.activeArticle,
              isDark: this.isDark,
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
