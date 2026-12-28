import {
  ART_VENN_ADAPTIVE,
  ART_VENN_WINDOW_INSETS,
  ArtVennArtworkPlate,
  ArtVennFontRegistry,
  ArtVennHaptics,
  ArtVennPersonalSeal,
  HARMONY_RADII,
  HARMONY_SPACING,
  HARMONY_TYPOGRAPHY,
  HDS_INNER_RADIUS_VP,
  HarmonyPalette,
  HdsCircularIconButton,
  HdsEmptyStateView,
  HdsSegmentOption,
  HdsStretchingTabStrip,
  buildSideLeafSlideTransition,
  resolveHarmonyPalette,
  resolveSmoothSpringCurve
} from '@artvenn/design-system';
import { ArticleDetail } from '@artvenn/core-model';
import { ColophonScrollView, ColophonStore } from '@artvenn/feature-colophon';
import { NewsStore } from '../state/NewsStore';
import { BlockNoteReaderView } from './BlockNoteReaderView';

/**
 * Pure HarmonyOS 6 HDS Editorial Article Reader (Section G.4 / ArtVenn v0.3):
 * - Top bar principal slot holds `HdsStretchingTabStrip(["正文", "题跋" / "评论"])` bound to a
 *   2-page horizontal `Swiper`: **swiping left anywhere in the article immediately slides into
 *   comments/colophons**, and swiping right returns to the exact paragraph you were reading!
 * - `研究` (`academic`) presents title/byline above a `Color.raised` `摘要` card; `资讯` (`news`)
 *   leads with the cover photo.
 * - End of article marks completion with a right-aligned `34×34vp` carved `ArtVennPersonalSeal`
 *   and a tappable `TalkCard` preview.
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

  @Local private activeReaderPage: number = 0;
  @Local private readerSwipeProgress: number = 0;
  @Local private readerSwiping: boolean = false;
  @Local private measuredWidthVp: number = 0;
  @Local private measuredHeightVp: number = 0;
  private readonly readerPagerController: SwiperController = new SwiperController();
  private readonly bodyScroller: Scroller = new Scroller();
  private loadedCommentsForArticleId: string = '';

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Computed
  get effectiveWidthVp(): number {
    return this.measuredWidthVp > 180 ? this.measuredWidthVp : ART_VENN_ADAPTIVE.windowWidthVp;
  }

  @Computed
  get isHoverLayout(): boolean {
    return ART_VENN_ADAPTIVE.isHoverMode;
  }

  /** Unfolded foldable / tablet side-by-side `左文右跋` split reading when comments/colophons open. */
  @Computed
  get useSideBySideComments(): boolean {
    return !this.isHoverLayout && this.effectiveWidthVp >= 600;
  }

  @Computed
  get readerTabs(): HdsSegmentOption[] {
    const count = this.colophonStore !== undefined &&
      this.store.activeArticle !== undefined &&
      this.colophonStore.targetId === this.store.activeArticle.id
      ? this.colophonStore.visibleTotal
      : 0;
    const commentLabel = this.isCalligraphyMode
      ? (count > 0 ? `题跋 ${count}` : '题跋')
      : (count > 0 ? `评论 ${count}` : '评论');
    return [
      { id: 'body', label: '正文', symbol: $r('sys.symbol.doc_plaintext') },
      { id: 'comments', label: commentLabel, symbol: $r('sys.symbol.ellipsis_message') }
    ];
  }

  aboutToAppear(): void {
    if (this.store.articleColophonOpen) {
      this.switchToReaderPage(1);
    }
  }

  @Monitor('store.activeArticleId')
  onActiveArticleIdChanged(): void {
    this.loadedCommentsForArticleId = '';
    this.readerSwiping = false;
    const targetPage = this.store.articleColophonOpen ? 1 : 0;
    this.activeReaderPage = targetPage;
    this.readerSwipeProgress = targetPage;
    try {
      this.bodyScroller.scrollEdge(Edge.Top);
    } catch {
      // Safe before first layout
    }
    if (targetPage === 1) {
      this.ensureArticleCommentsLoaded();
    }
  }

  @Monitor('store.articleColophonOpen')
  onColophonFlagChanged(): void {
    if (this.store.articleColophonOpen && this.activeReaderPage !== 1) {
      this.switchToReaderPage(1);
    } else if (!this.store.articleColophonOpen && this.activeReaderPage !== 0) {
      this.switchToReaderPage(0);
    }
  }

  private ensureArticleCommentsLoaded(): void {
    const artId = this.store.activeArticle?.id ?? this.store.activeArticleId;
    if (artId.length === 0 || this.loadedCommentsForArticleId === artId) {
      return;
    }
    this.loadedCommentsForArticleId = artId;
    // Do not clobber an in-progress notification deep-link (`locateComment`) already targeting this article!
    if (
      this.colophonStore !== undefined &&
      this.colophonStore.targetType === 'article' &&
      this.colophonStore.targetId === artId &&
      (
        this.colophonStore.loading ||
        this.colophonStore.highlightedCommentId.length > 0 ||
        this.colophonStore.comments.length > 0
      )
    ) {
      return;
    }
    this.onOpenColophon(artId, this.store.activeArticle?.title ?? '');
  }

  private switchToReaderPage(pageIdx: number): void {
    const clamped = pageIdx === 1 ? 1 : 0;
    this.readerSwiping = false;
    this.activeReaderPage = clamped;
    this.readerSwipeProgress = clamped;
    this.store.articleColophonOpen = clamped === 1;
    if (clamped === 1) {
      this.ensureArticleCommentsLoaded();
    }
    if (!this.useSideBySideComments && this.store.activeArticle !== undefined) {
      this.readerPagerController.changeIndex(clamped, !this.reduceMotion);
    }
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
  ArticleBodyScroll(article: ArticleDetail) {
    Scroll(this.bodyScroller) {
      Column({ space: 18 }) {
        // News articles place cover image above title; academic papers place title above raised Abstract card
        if (article.presentation !== 'academic') {
          if (this.coverSrcOf(article).length > 0) {
            Image(this.coverSrcOf(article))
              .width('100%')
              .aspectRatio(1.5)
              .borderRadius(HDS_INNER_RADIUS_VP)
              .objectFit(ImageFit.Cover)
              .backgroundColor(this.palette.mat)
          } else if (this.qaShowcaseEnabled && this.coverMediaIdOf(article).length > 0) {
            Stack() {
              ArtVennArtworkPlate({
                itemId: article.id,
                mediaId: this.coverMediaIdOf(article),
                title: article.title,
                subtitle: article.section ?? '',
                isDark: this.isDark,
                allowQaShowcase: this.qaShowcaseEnabled
              })
                .width('100%')
                .height('100%')
            }
            .width('100%')
            .aspectRatio(1.5)
            .borderRadius(HDS_INNER_RADIUS_VP)
            .clip(true)
          }
        }

        Row({ space: 8 }) {
          Text(article.section ?? (article.presentation === 'academic' ? '研究专论' : '编辑部资讯'))
            .fontSize(12)
            .fontWeight(FontWeight.Medium)
            .fontColor(this.palette.seal)
          if (article.issue !== null) {
            Text(`· ${article.issue}`)
              .fontSize(12)
              .fontColor(this.palette.inkThird)
          }
        }
        .width('100%')

        Text(article.title)
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(HARMONY_TYPOGRAPHY.pageTitleFp)
          .lineHeight(38)
          .fontColor(this.palette.ink)
          .textShadow(ArtVennFontRegistry.computeHairlineShadow(HARMONY_TYPOGRAPHY.pageTitleFp, this.palette.ink))
          .width('100%')

        if (article.subtitle !== null && article.subtitle.length > 0) {
          Text(article.subtitle)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(18)
            .lineHeight(27)
            .fontColor(this.palette.inkSecond)
            .width('100%')
        }

        Row({ space: 10 }) {
          Text(article.byline)
            .fontSize(13)
            .fontColor(this.palette.inkSecond)
          Text('·').fontSize(12).fontColor(this.palette.inkThird)
          Text(article.publishedAt.slice(0, 10))
            .fontSize(12)
            .fontColor(this.palette.inkThird)
        }
        .width('100%')
        .padding({ bottom: 10 })
        .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })

        // Raised Abstract card (`摘要`) for academic/special articles
        if (article.summary !== null && article.summary.length > 0) {
          Column({ space: 6 }) {
            Text('提要')
              .fontSize(11)
              .fontWeight(FontWeight.Medium)
              .fontColor(this.palette.seal)
              .width('100%')
            Text(article.summary)
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(15)
              .lineHeight(24)
              .fontColor(this.palette.inkSecond)
              .width('100%')
          }
          .width('100%')
          .padding(16)
          .borderRadius(16)
          .backgroundColor(this.palette.raised)
          .border({ width: 0.6, color: this.palette.borderRule })
        }

        BlockNoteReaderView({
          article: article,
          isDark: this.isDark,
          qaShowcaseEnabled: this.qaShowcaseEnabled,
          resolveMediaUrl: this.resolveMediaUrl,
          onOpenUrl: this.onOpenUrl,
          onOpenCatalog: this.onOpenCatalog
        })

        // End-of-article right-aligned 34×34vp carved PersonalSeal
        Row() {
          Blank()
          ArtVennPersonalSeal({
            label: article.byline,
            sizeVp: 36,
            isDark: this.isDark
          })
        }
        .width('100%')
        .padding({ top: 10, bottom: 6 })

        // Tappable TalkCard (`左滑或点击展阅题跋/评论`)
        Row({ space: 10 }) {
          SymbolGlyph($r('sys.symbol.ellipsis_message'))
            .fontSize(16)
            .fontColor([this.palette.seal])
          Column({ space: 2 }) {
            Text(this.isCalligraphyMode ? '文章题跋' : '读者评论')
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(16)
              .fontColor(this.palette.ink)
            Text('向左滑动屏幕或点击此处，即可展阅与题写评论')
              .fontSize(12)
              .fontColor(this.palette.inkThird)
          }
          .alignItems(HorizontalAlign.Start)
          .layoutWeight(1)

          SymbolGlyph($r('sys.symbol.chevron_right'))
            .fontSize(14)
            .fontColor([this.palette.inkThird])
        }
        .width('100%')
        .padding(16)
        .borderRadius(16)
        .backgroundColor(this.palette.raised)
        .shadow(this.isDark ? undefined : ShadowStyle.OUTER_DEFAULT_XS)
        .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.98 })
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.switchToReaderPage(1);
        })
      }
      .width('100%')
      .constraintSize({ maxWidth: HARMONY_SPACING.readingContainerMaxVp })
      .padding({
        left: Math.max(ART_VENN_ADAPTIVE.sideMarginVp, ART_VENN_WINDOW_INSETS.leftVp) + 2,
        right: Math.max(ART_VENN_ADAPTIVE.sideMarginVp, ART_VENN_WINDOW_INSETS.rightVp) + 2,
        top: 12,
        bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 24
      })
    }
    .edgeEffect(EdgeEffect.Spring)
    .scrollBar(BarState.Off)
    .width('100%')
    .height('100%')
    .align(Alignment.Top)
  }

  @Builder
  ArticleCommentsPage() {
    Column() {
      if (this.colophonStore !== undefined) {
        Scroll() {
          Column() {
            ColophonScrollView({
              store: this.colophonStore,
              isCalligraphyMode: this.isCalligraphyMode,
              isSignedIn: this.isSignedIn,
              isDark: this.isDark,
              reduceMotion: this.reduceMotion,
              qaShowcaseEnabled: this.qaShowcaseEnabled,
              customColumnHeightVp: this.measuredHeightVp > 280
                ? Math.min(
                    500,
                    Math.max(
                      240,
                      Math.round(
                        this.measuredHeightVp -
                        ART_VENN_WINDOW_INSETS.topBarContentOffsetVp -
                        ART_VENN_WINDOW_INSETS.standaloneBottomPadVp -
                        120
                      )
                    )
                  )
                : 0,
              resolveMediaUrl: (rawSrc: string) => this.resolveMediaUrl(rawSrc),
              onRequestSignIn: this.onRequireSignIn,
              onOpenAuthor: (authorId: string) => {
                this.onOpenAuthor(authorId);
              },
              onReportComment: this.onReportComment
            })
          }
          .width('100%')
          .padding({ bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 12 })
        }
        .edgeEffect(EdgeEffect.Spring)
        .scrollBar(BarState.Off)
        .width('100%')
        .layoutWeight(1)
      }
    }
    .width('100%')
    .height('100%')
  }

  build() {
    Column() {
      // HDS Top Navigation Bar with centered `正文 | 评论 N` stretching tab strip
      Row({ space: 10 }) {
        HdsCircularIconButton({
          symbol: $r('sys.symbol.chevron_left'),
          label: '返回上一页',
          isDark: this.isDark,
          onTap: () => {
            if (this.activeReaderPage === 1) {
              this.switchToReaderPage(0);
            } else {
              this.onBack();
            }
          }
        })

        Scroll() {
          Row() {
            HdsStretchingTabStrip({
              options: this.readerTabs,
              selectedId: this.activeReaderPage === 0 ? 'body' : 'comments',
              progress: this.readerSwipeProgress,
              isDragging: this.readerSwiping,
              isDark: this.isDark,
              reduceMotion: this.reduceMotion,
              itemWidthVp: this.effectiveWidthVp < 360 ? 64 : 74,
              onSelect: (id: string) => {
                this.readerSwiping = false;
                this.switchToReaderPage(id === 'comments' ? 1 : 0);
              }
            })
          }
          .constraintSize({ minWidth: '100%' })
          .justifyContent(FlexAlign.Center)
        }
        .scrollable(ScrollDirection.Horizontal)
        .scrollBar(BarState.Off)
        .layoutWeight(1)

        HdsCircularIconButton({
          symbol: $r('sys.symbol.square_and_pencil'),
          label: this.isCalligraphyMode ? '写题跋' : '写评论',
          active: true,
          isDark: this.isDark,
          onTap: () => {
            this.switchToReaderPage(1);
            if (this.colophonStore !== undefined) {
              if (!this.isSignedIn) {
                this.onRequireSignIn();
              } else {
                this.colophonStore.beginInscribe();
              }
            }
          }
        })
      }
      .width('100%')
      .padding({
        left: Math.max(14, ART_VENN_WINDOW_INSETS.leftVp),
        right: Math.max(14, ART_VENN_WINDOW_INSETS.rightVp),
        top: ART_VENN_WINDOW_INSETS.topBarPadVp,
        bottom: 4
      })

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
              this.store.openArticle(this.store.activeArticleId, false);
            }
          })
        }
        .padding(24)
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.activeArticle !== undefined) {
        if (this.isHoverLayout && this.activeReaderPage === 0) {
          Column({ space: 0 }) {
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
                ArtVennArtworkPlate({
                  itemId: this.store.activeArticle.id,
                  mediaId: this.coverMediaIdOf(this.store.activeArticle),
                  title: this.store.activeArticle.title,
                  subtitle: this.store.activeArticle.section ?? '',
                  isDark: this.isDark,
                  allowQaShowcase: this.qaShowcaseEnabled
                })
                  .width('100%')
                  .layoutWeight(1)
                  .borderRadius(HDS_INNER_RADIUS_VP)
                  .clip(true)
              }
            }
            .id('articleCoverStage')
            .width('100%')
            .height(
              ART_VENN_ADAPTIVE.hoverUpperHeightVp > 0
                ? Math.max(110, ART_VENN_ADAPTIVE.hoverUpperHeightVp - ART_VENN_WINDOW_INSETS.topBarPadVp - 52)
                : '44%'
            )
            .clip(true)
            .padding({
              left: Math.max(ART_VENN_ADAPTIVE.sideMarginVp, ART_VENN_WINDOW_INSETS.leftVp),
              right: Math.max(ART_VENN_ADAPTIVE.sideMarginVp, ART_VENN_WINDOW_INSETS.rightVp),
              top: 8,
              bottom: 8
            })

            Column()
              .width('100%')
              .height(ART_VENN_ADAPTIVE.hoverCreaseHeightVp > 0 ? ART_VENN_ADAPTIVE.hoverCreaseHeightVp : 24)
              .backgroundColor(this.palette.paper)

            Column() {
              this.ArticleBodyScroll(this.store.activeArticle)
            }
            .width('100%')
            .layoutWeight(1)
            .clip(true)
            .backgroundColor(this.palette.paper)
            .border({ width: { top: 0.6 }, color: this.palette.borderRule })
          }
          .width('100%')
          .layoutWeight(1)
        } else if (this.useSideBySideComments) {
          // Unfolded Book-Fold Persistent Split Reading (`左文右跋` avoiding vertical center crease!)
          // Keeps ArticleBodyScroll mounted in one persistent Row so toggling `题跋` preserves exact scroll offset.
          Row({ space: 0 }) {
            Column() {
              this.ArticleBodyScroll(this.store.activeArticle)
            }
            .layoutWeight(
              this.activeReaderPage === 1
                ? Math.round(ART_VENN_ADAPTIVE.fullScreenLeftLeafRatio * 100)
                : 100
            )
            .height('100%')

            if (this.activeReaderPage === 1) {
              Column() {
                Column()
                  .width(0.6)
                  .height('100%')
                  .backgroundColor(this.palette.borderRule)
              }
              .width(ART_VENN_ADAPTIVE.verticalSpineGapVp)
              .height('100%')
              .alignItems(HorizontalAlign.Center)
              .backgroundColor(this.palette.paper)

              Column() {
                this.ArticleCommentsPage()
              }
              .layoutWeight(100 - Math.round(ART_VENN_ADAPTIVE.fullScreenLeftLeafRatio * 100))
              .height('100%')
              .backgroundColor(this.palette.raised)
              .transition(buildSideLeafSlideTransition(this.reduceMotion))
            }
          }
          .width('100%')
          .layoutWeight(1)
        } else {
          // Compact Folded Phone: 2-Page Horizontal Swiper (`正文` <-> `题跋/评论`)
          Swiper(this.readerPagerController) {
            this.ArticleBodyScroll(this.store.activeArticle)
            this.ArticleCommentsPage()
          }
          .index(this.activeReaderPage)
          .loop(false)
          .indicator(false)
          .cachedCount(1)
          .effectMode(EdgeEffect.Spring)
          .curve(resolveSmoothSpringCurve(this.reduceMotion))
          .duration(this.reduceMotion ? 0 : 260)
          .onGestureSwipe((index: number, extraInfo: SwiperAnimationEvent) => {
            const w = Math.max(260, this.effectiveWidthVp);
            this.readerSwiping = true;
            const frac = Math.max(-1, Math.min(1, -extraInfo.currentOffset / w));
            this.readerSwipeProgress = Math.max(0, Math.min(1, index + frac));
          })
          .onAnimationStart((_index: number, targetIndex: number) => {
            this.readerSwiping = false;
            this.readerSwipeProgress = targetIndex;
          })
          .onAnimationEnd((idx: number) => {
            this.readerSwiping = false;
            this.readerSwipeProgress = idx;
          })
          .onChange((idx: number) => {
            ArtVennHaptics.trigger('selection_tick');
            this.readerSwiping = false;
            this.activeReaderPage = idx;
            this.readerSwipeProgress = idx;
            this.store.articleColophonOpen = idx === 1;
            if (idx === 1) {
              this.ensureArticleCommentsLoaded();
            }
          })
          .width('100%')
          .layoutWeight(1)
        }
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
    .onAreaChange((_oldArea: Area, newArea: Area) => {
      const w = Number(newArea.width);
      const h = Number(newArea.height);
      if (Number.isFinite(w) && w > 180 && Math.abs(w - this.measuredWidthVp) >= 1) {
        this.measuredWidthVp = w;
      }
      if (Number.isFinite(h) && h > 180 && Math.abs(h - this.measuredHeightVp) >= 1) {
        this.measuredHeightVp = h;
      }
    })
  }
}
