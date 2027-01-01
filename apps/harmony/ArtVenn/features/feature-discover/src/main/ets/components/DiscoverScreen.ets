import { SymbolGlyphModifier } from '@kit.ArkUI';
import {
  HdsNavigation,
  HdsNavigationTitleMode
} from '@kit.UIDesignKit';
import {
  ART_VENN_ADAPTIVE,
  ART_VENN_WINDOW_INSETS,
  ArtVennArtworkPlate,
  ArtVennFontRegistry,
  ArtVennHaptics,
  ArtVennPersonalSeal,
  ArtVennWoodenPlaque,
  HARMONY_RADII,
  HARMONY_TYPOGRAPHY,
  HDS_CARD_RADIUS_VP,
  HarmonyPalette,
  HdsCircularIconButton,
  HdsEmptyStateView,
  buildHdsTitleBarStyle,
  formatChineseCount,
  formatProvinceStageBadge,
  formatQuietFeedDate,
  resolveHarmonyPalette,
  resolveSmoothSpringCurve
} from '@artvenn/design-system';
import {
  CatalogMediaItem,
  DiscoverInterestOption,
  DiscoverItem,
  DiscussionComment,
  InterestDimension
} from '@artvenn/core-model';
import {
  clampDiscoverStageAspectRatio,
  pickRenditionForSlot
} from '@artvenn/core-media';
import { FeedLayoutPreference } from '@artvenn/core-storage';
import { VerticalBlockCanvas } from '@artvenn/vertical-text';
import { DiscoverFeedStore, INTEREST_CARD_AFTER_INDEX } from '../state/DiscoverFeedStore';

/**
 * Single Calligraphy-Mode Discover Post Row (`PostRow` + Physical Reversed-Index RTL `Strip`):
 * - `计白当黑` spacing: ZERO card boxes, ZERO borders, ZERO horizontal dividers — sits directly
 *   on `Color.paper`, separated purely by `36vp` vertical breathing room.
 * - Catalog posts: NO fake author header; Community posts: `36vp` circular Avatar + Nickname +
 *   `ArtVennWoodenPlaque` (`斋号`) + `关注 / 已关注` capsule.
 * - Physical Reversed-Index Horizontal Handscroll (`Swiper` anchored at rightmost slide `Pic 1`):
 *   `[Index 0 (leftmost): Inline 题跋 Vertical Preview] , [Pic N] , ... , [Index N (rightmost): Pic 1]`.
 *   Swiping right-to-left unrolls Pic 1 -> Pic 2 -> ... -> Inline `题跋` Preview with 120fps native
 *   paging physics, `StripDots` (leftmost `8x8 -> 10x10vp` square vermilion seal + RTL photo dots),
 *   and Two-Swipe Safety `PullHint` (`"打开题跋"` -> seal-red `"松手打开"` at `> 26vp` overscroll).
 * - Text-only Community posts render `WordsStage` (vertical Song columns on `Color.mat` + `20vp`
 *   `ArtVennPersonalSeal`) instead of a broken image box.
 * - `ActionRow`: `喜欢` (optimistic heart), `题跋` (smoothly scrolls strip to inline `题跋` page,
 *   or opens full `ColophonPage` if already there!), `收藏`, far-right `分享`, and quiet `M月d日` date.
 */
@ComponentV2
struct DiscoverCalligraphyPostRow {
  @Param @Require item: DiscoverItem;
  @Param @Require store: DiscoverFeedStore;
  @Param @Require backendOrigin: string;
  @Param allowLoopbackHttp: boolean = true;
  @Param isDark: boolean = false;
  @Param highContrast: boolean = false;
  @Param reduceMotion: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param isSignedIn: boolean = false;
  @Param currentAccountId: string = '';
  @Param stageWidthVp: number = 358;
  @Param viewportHeightVp: number = 780;
  @Param useWideFolioSpread: boolean = false;
  @Param onOpenItem: (item: DiscoverItem, openColophon: boolean, startInscribe?: boolean) => void = () => {};
  @Param onOpenAuthor: (authorId: string) => void = () => {};
  @Param onQuickFavorite: (item: DiscoverItem) => void = () => {};
  @Param onQuickShare: (item: DiscoverItem) => void = () => {};
  @Param onRequireSignIn: () => void = () => {};

  @Local private currentVisualIndex: number = -1;
  @Local private visualSwipeProgress: number = -1;
  @Local private unfoldedFullText: boolean = false;
  @Local private overscrollPullVp: number = 0;
  @Local private armedForOverscrollOpen: boolean = false;
  @Local private thresholdTickFired: boolean = false;

  private readonly stripSwiper: SwiperController = new SwiperController();

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Computed
  get slides(): CatalogMediaItem[] {
    if (this.item.gallery.length > 0) {
      return this.item.gallery.slice();
    }
    if (this.item.media !== undefined) {
      return [this.item.media];
    }
    return [];
  }

  @Computed
  get reversedSlides(): CatalogMediaItem[] {
    // Physical LTR order: [Pic N, ..., Pic 2, Pic 1] so Pic 1 sits at the rightmost index!
    const copy = this.slides.slice();
    copy.reverse();
    return copy;
  }

  private effectiveVisualIndex(): number {
    if (this.currentVisualIndex < 0) {
      return this.slides.length;
    }
    return Math.max(0, Math.min(this.slides.length, this.currentVisualIndex));
  }

  private effectiveVisualProgress(): number {
    if (this.visualSwipeProgress < 0 || !Number.isFinite(this.visualSwipeProgress)) {
      return this.effectiveVisualIndex();
    }
    return Math.max(0, Math.min(this.slides.length, this.visualSwipeProgress));
  }

  private colophonSealProximity(): number {
    return Math.max(0, Math.min(1, 1 - this.effectiveVisualProgress()));
  }

  private photoDotProximity(dotVisualIdx: number): number {
    return Math.max(0, Math.min(1, 1 - Math.abs(this.effectiveVisualProgress() - dotVisualIdx)));
  }

  private picOneStageBadgeOpacity(): number {
    if (this.slides.length === 0) {
      return 0;
    }
    // Smoothly fades badge out onto `题跋` preview (`visualProgress -> 0`)
    return Math.max(0, Math.min(1, this.effectiveVisualProgress()));
  }

  private stageHeightVp(): number {
    const list = this.slides;
    const first = list.length > 0 ? list[0] : undefined;
    const ratio = first !== undefined
      ? clampDiscoverStageAspectRatio(first.width, first.height)
      : 1.05;
    const w = this.useWideFolioSpread
      ? Math.max(280, Math.min(Math.round(this.stageWidthVp * 0.56), 540))
      : Math.max(260, Math.min(this.stageWidthVp, 600));
    const rawH = Math.round(w * ratio);
    // On unfolded square/wide foldables, cap stage height to ~58% of viewport so image + title + actions sit harmoniously in one view!
    if (this.stageWidthVp >= 520 && this.viewportHeightVp > 360) {
      const maxAdaptiveH = Math.max(300, Math.round(this.viewportHeightVp * (this.useWideFolioSpread ? 0.62 : 0.56)));
      return Math.min(rawH, maxAdaptiveH);
    }
    return rawH;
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

  private catalogMetaSubtitle(): string {
    if (this.item.target.type !== 'catalog') {
      return '';
    }
    const parts: string[] = [];
    if (this.item.periodLabel !== undefined && this.item.periodLabel.length > 0) {
      parts.push(this.item.periodLabel);
    }
    for (let i = 0; i < this.item.contributors.length; i++) {
      const c = this.item.contributors[i];
      if (c.role === 'calligrapher') {
        parts.push(c.traditionallyAttributed ? `传 ${c.name}` : c.name);
        break;
      }
    }
    if (this.item.scriptStyle !== undefined && this.item.scriptStyle.length > 0) {
      parts.push(this.item.scriptStyle);
    }
    return parts.join(' · ');
  }

  private cleanExcerptText(): string {
    const raw = (this.item.excerpt ?? '').trim();
    if (raw.startsWith('释文：')) {
      return raw.slice('释文：'.length).trim();
    }
    return raw;
  }

  private effectiveSideMarginLeftVp(): number {
    const leftCutout = ART_VENN_ADAPTIVE.useVerticalTabRail ? 0 : ART_VENN_WINDOW_INSETS.leftVp;
    return Math.max(ART_VENN_ADAPTIVE.sideMarginVp, leftCutout);
  }

  private effectiveSideMarginRightVp(): number {
    return Math.max(ART_VENN_ADAPTIVE.sideMarginVp, ART_VENN_WINDOW_INSETS.rightVp);
  }

  private wordsStageMaxColumns(): number {
    const colW = this.cleanExcerptText().length < 48 ? 44 : 38;
    const avail = Math.max(180, this.stageWidthVp - 44);
    return Math.max(4, Math.min(8, Math.floor(avail / colW)));
  }

  private isExcerptTruncatable(): boolean {
    const txt = this.cleanExcerptText();
    return this.item.target.type === 'catalog' ? txt.length > 42 : txt.length > 64;
  }

  private lastBoundItemKey: string = '';
  private lastBoundSlideCount: number = -1;

  aboutToAppear(): void {
    this.syncRowItemState(true);
  }

  @Monitor('item', 'store.previewRevision')
  onRowItemOrPreviewChanged(): void {
    this.syncRowItemState(false);
  }

  private syncRowItemState(forceReset: boolean): void {
    const key = `${this.item.target.type}:${this.item.target.id}`;
    const slideCount = this.slides.length;
    if (forceReset || key !== this.lastBoundItemKey || slideCount !== this.lastBoundSlideCount) {
      this.lastBoundItemKey = key;
      this.lastBoundSlideCount = slideCount;
      this.currentVisualIndex = slideCount;
      this.visualSwipeProgress = slideCount;
      this.overscrollPullVp = 0;
      this.armedForOverscrollOpen = false;
      this.thresholdTickFired = false;
    }
    this.store.ensureItemPreviewLoaded(this.item);
  }

  @Builder
  PostHeaderView() {
    // Author header ONLY on Community works — NEVER fabricate an official account on Catalog records!
    if (this.item.target.type === 'work' && this.item.authorId !== undefined && this.item.authorId.length > 0) {
      Row({ space: 10 }) {
        Row({ space: 10 }) {
          Column() {
            Text(Array.from(this.item.contributors.length > 0 ? this.item.contributors[0].name : '书')[0] ?? '书')
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(15)
              .fontColor(this.palette.ink)
          }
          .width(36)
          .height(36)
          .borderRadius(18)
          .justifyContent(FlexAlign.Center)
          .backgroundColor(this.palette.slot)

          Row({ space: 8 }) {
            Text(this.item.contributors.length > 0 ? this.item.contributors[0].name : '书友')
              .fontFamily(ArtVennFontRegistry.resolveFamily('interface'))
              .fontSize(15)
              .fontWeight(FontWeight.Medium)
              .fontColor(this.palette.ink)
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
              .flexShrink(1)

            if (this.item.authorStudioName !== undefined && this.item.authorStudioName.length > 0) {
              ArtVennWoodenPlaque({
                studioName: this.item.authorStudioName,
                isDark: this.isDark,
                vertical: false,
                fontSizeFp: 11
              })
            }
          }
          .layoutWeight(1)
        }
        .layoutWeight(1)
        .onClick(() => {
          if (this.item.authorId !== undefined) {
            ArtVennHaptics.trigger('selection_tick');
            this.onOpenAuthor(this.item.authorId);
          }
        })

        if (this.isSignedIn && this.item.authorId !== this.currentAccountId) {
          Button(this.store.isAuthorFollowed(this.item.authorId) ? '已关注' : '关注')
            .type(ButtonType.Capsule)
            .height(30)
            .fontSize(12)
            .backgroundColor(
              this.store.isAuthorFollowed(this.item.authorId) ? Color.Transparent : this.palette.seal
            )
            .fontColor(
              this.store.isAuthorFollowed(this.item.authorId) ? this.palette.ink : this.palette.onSeal
            )
            .border({
              width: this.store.isAuthorFollowed(this.item.authorId) ? 0.8 : 0,
              color: this.palette.borderStrong
            })
            .onClick(async () => {
              if (this.item.authorId !== undefined) {
                ArtVennHaptics.trigger('toggle_on');
                await this.store.toggleAuthorFollow(this.item.authorId);
              }
            })
        }
      }
      .width('100%')
      .constraintSize({ minHeight: 42 })
      .padding({ left: this.effectiveSideMarginLeftVp(), right: this.effectiveSideMarginRightVp() })
    }
  }

  @Builder
  InlineColophonPreviewSlide(heightVp: number) {
    // Fixed W x H stage on Color.paper rendering REAL vertical colophons + left 44vp aside strip
    Stack({ alignContent: Alignment.Start }) {
      Row({ space: 0 }) {
        // Leftmost reserved 44vp aside strip: top "余N则" + bottom seal-red "写题跋"
        Column() {
          Column({ space: 2 }) {
            Text(
              this.store.previewColophonTotalFor(this.item) > 0
                ? `余\n${formatChineseCount(this.store.previewColophonTotalFor(this.item))}\n则`
                : '尚\n无\n题\n跋'
            )
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(14)
              .lineHeight(18)
              .fontColor(this.palette.inkSecond)
              .textAlign(TextAlign.Center)
          }
          .padding({ top: 18, bottom: 12 })
          .width(44)
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.onOpenItem(this.item, true, false);
          })

          Blank()

          Column({ space: 4 }) {
            SymbolGlyph($r('sys.symbol.paintbrush_pointed'))
              .fontSize(14)
              .fontColor([this.palette.seal])
            Text('写\n题\n跋')
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(14)
              .lineHeight(18)
              .fontColor(this.palette.seal)
              .textAlign(TextAlign.Center)
          }
          .padding({ top: 12, bottom: 20 })
          .width(44)
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.onOpenItem(this.item, true, true);
          })
        }
        .width(44)
        .height(heightVp)
        .border({ width: { right: 0.5 }, color: this.palette.borderRule })

        // Middle area: real vertical colophon columns growing right-to-left
        Row({ space: 18 }) {
          if (this.store.previewColophonsFor(this.item).length === 0) {
            Column() {
              Text('展\n卷\n静\n候\n首\n跋')
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(18)
                .lineHeight(26)
                .fontColor(this.palette.inkThird)
            }
            .height(heightVp - 44)
            .justifyContent(FlexAlign.Start)
            .padding({ top: 18 })
          } else {
            ForEach(
              this.store.previewColophonsFor(this.item).slice(0, 2).reverse(),
              (col: DiscussionComment) => {
                Stack({ alignContent: Alignment.TopEnd }) {
                  VerticalBlockCanvas({
                    text: col.text,
                    authorPrefix: col.author.displayName,
                    fontSizeFp: 18,
                    columnWidthVp: 34,
                    columnHeightVp: Math.max(180, heightVp - 44),
                    glyphStepVp: 21,
                    firstColumnTopInsetVp: 30,
                    maxColumns: 3,
                    isDark: this.isDark
                  })
                  Column() {
                    Text(col.author.displayName.slice(0, 1))
                      .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                      .fontSize(10)
                      .fontColor(this.palette.ink)
                  }
                  .width(22)
                  .height(22)
                  .borderRadius(11)
                  .justifyContent(FlexAlign.Center)
                  .backgroundColor(this.palette.slot)
                  .margin({ right: 6, top: 2 })
                }
              },
              (col: DiscussionComment) => `iprev_${col.id}`
            )
          }
        }
        .layoutWeight(1)
        .height(heightVp)
        .clip(true)
        .justifyContent(FlexAlign.End)
        .alignItems(VerticalAlign.Center)
        .padding({ left: 10, right: 12 })
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.onOpenItem(this.item, true, false);
        })

        // Rightmost 16vp inset: 28fp vertical "题跋" Song title
        Column() {
          Text('题\n跋')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(28)
            .lineHeight(36)
            .fontColor(this.palette.ink)
        }
        .width(40)
        .height(heightVp)
        .justifyContent(FlexAlign.Start)
        .padding({ top: 22, right: 12 })
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.onOpenItem(this.item, true, false);
        })
      }
      .width('100%')
      .height(heightVp)
      .translate({ x: this.overscrollPullVp })

      // Left-edge Two-Swipe Safety PullHint ("打开题跋" -> seal-red "松手打开" past 26vp!)
      if (this.overscrollPullVp > 4) {
        Row({ space: 2 }) {
          SymbolGlyph($r('sys.symbol.chevron_left'))
            .fontSize(12)
            .fontColor([this.overscrollPullVp > 26 ? this.palette.seal : this.palette.inkThird])
          Text((this.overscrollPullVp > 26 ? '松手打开' : '打开题跋').split('').join('\n'))
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(13)
            .lineHeight(17)
            .fontColor(this.overscrollPullVp > 26 ? this.palette.seal : this.palette.inkThird)
        }
        .width(38)
        .height(heightVp)
        .justifyContent(FlexAlign.Center)
        .alignItems(VerticalAlign.Center)
        .position({ x: 4, y: 0 })
      }
    }
    .width('100%')
    .height(heightVp)
    .backgroundColor(this.palette.paper)
    .border({ width: { top: 0.5, bottom: 0.5 }, color: this.palette.borderRule })
    .parallelGesture(
      PanGesture({ direction: PanDirection.Right, distance: 8 })
        .onActionStart(() => {
          // Two-swipe safety guard (`goesOn`): ONLY arm if already settled on `题跋` preview!
          this.armedForOverscrollOpen = this.effectiveVisualIndex() === 0;
          this.thresholdTickFired = false;
        })
        .onActionUpdate((event: GestureEvent) => {
          if (!this.armedForOverscrollOpen) {
            return;
          }
          const raw = Math.max(0, event.offsetX);
          const damped = raw <= 32 ? raw : 32 + (raw - 32) * 0.32;
          this.overscrollPullVp = damped;
          if (raw > 26 && !this.thresholdTickFired) {
            this.thresholdTickFired = true;
            ArtVennHaptics.trigger('rigid_send_or_stamp');
          } else if (raw <= 26) {
            this.thresholdTickFired = false;
          }
        })
        .onActionEnd((event: GestureEvent) => {
          const shouldOpen = this.armedForOverscrollOpen && event.offsetX > 26;
          this.overscrollPullVp = 0;
          this.armedForOverscrollOpen = false;
          this.thresholdTickFired = false;
          if (shouldOpen) {
            this.onOpenItem(this.item, true, false);
          }
        })
        .onActionCancel(() => {
          this.overscrollPullVp = 0;
          this.armedForOverscrollOpen = false;
          this.thresholdTickFired = false;
        })
    )
  }

  @Builder
  ArtworkStageSlide(media: CatalogMediaItem, heightVp: number, isPicOne: boolean) {
    Stack({ alignContent: Alignment.TopEnd }) {
      if (this.resolveImageSrc(media, 1080).length > 0) {
        Image(this.resolveImageSrc(media, 1080))
          .width('100%')
          .height(heightVp)
          .objectFit(this.item.target.type === 'catalog' || media.feed?.fit !== 'contain' ? ImageFit.Cover : ImageFit.Contain)
          .backgroundColor(media.placeholderColor ?? this.palette.mat)
      } else {
        ArtVennArtworkPlate({
          itemId: this.item.target.id,
          mediaId: media.id,
          title: this.item.title,
          subtitle: media.alt,
          isDark: this.isDark,
          allowQaShowcase: this.qaShowcaseEnabled
        })
          .width('100%')
          .height(heightVp)
      }

      if (
        isPicOne &&
        this.item.target.type === 'catalog' &&
        formatProvinceStageBadge(this.item.province).length > 0
      ) {
        // Always-dark crisp OnPhoto.shade capsule (`#A81A1917` + `#F4F0E6`), fading smoothly onto `题跋`
        Text(formatProvinceStageBadge(this.item.province))
          .fontFamily(ArtVennFontRegistry.resolveFamily('interface'))
          .fontSize(11)
          .fontWeight(FontWeight.Medium)
          .fontColor('#F4F0E6')
          .padding({ left: 10, right: 10, top: 4, bottom: 4 })
          .borderRadius(12)
          .backgroundColor('#A81A1917')
          .opacity(this.picOneStageBadgeOpacity())
          .margin({ top: 10, right: 10 })
      }
    }
    .width('100%')
    .height(heightVp)
    .onClick(() => {
      ArtVennHaptics.trigger('selection_tick');
      this.onOpenItem(this.item, false, false);
    })
  }

  @Builder
  WordsStageView() {
    // Signature vertical calligraphy stage for text-only Community posts (`WordsStage` + `PersonalSeal`)
    Stack({ alignContent: Alignment.BottomStart }) {
      Row() {
        VerticalBlockCanvas({
          text: this.cleanExcerptText().length > 0 ? this.cleanExcerptText() : this.item.title,
          fontSizeFp: this.cleanExcerptText().length < 48 ? 24 : 20,
          columnWidthVp: this.cleanExcerptText().length < 48 ? 44 : 38,
          columnHeightVp: 244,
          glyphStepVp: this.cleanExcerptText().length < 48 ? 27 : 22,
          firstColumnTopInsetVp: 8,
          maxColumns: this.wordsStageMaxColumns(),
          isDark: this.isDark
        })
      }
      .width('100%')
      .padding({ left: 26 })
      .height(276)
      .clip(true)
      .justifyContent(FlexAlign.End)
      .alignItems(VerticalAlign.Center)
      .padding({ left: 22, right: 22 })

      Row() {
        ArtVennPersonalSeal({
          label: this.item.authorStudioName ?? (this.item.contributors.length > 0 ? this.item.contributors[0].name : '游于艺'),
          sizeVp: 24,
          isDark: this.isDark
        })
      }
      .padding({ left: 20, bottom: 14 })
    }
    .width('100%')
    .height(276)
    .clip(true)
    .backgroundColor(this.palette.mat)
    .onClick(() => {
      ArtVennHaptics.trigger('selection_tick');
      this.onOpenItem(this.item, false, false);
    })
  }

  @Builder
  RtlStripDotsRow() {
    // Directly under stage: leading `实况` pill (never overlaid on artwork!) + centered RTL `StripDots`
    Stack({ alignContent: Alignment.Center }) {
      if (this.item.live) {
        Row({ space: 4 }) {
          SymbolGlyph($r('sys.symbol.livephoto'))
            .fontSize(12)
            .fontColor([this.palette.inkSecond])
          Text('实况')
            .fontSize(11)
            .fontColor(this.palette.inkSecond)
        }
        .padding({ left: 8, right: 8, top: 2, bottom: 2 })
        .borderRadius(10)
        .backgroundColor(this.palette.grouped)
        .position({ x: this.effectiveSideMarginLeftVp(), y: 2 })
      }

      Row({ space: 7 }) {
        // Leftmost: `题跋` square vermilion seal (`8x8 @ 0.28` -> `10x10 @ 1.0` via GPU-composited scale, zero layout thrash!)
        Row()
          .width(10)
          .height(10)
          .borderRadius(2)
          .backgroundColor(this.palette.seal)
          .scale({
            x: 0.8 + 0.2 * this.colophonSealProximity(),
            y: 0.8 + 0.2 * this.colophonSealProximity()
          })
          .opacity(0.28 + 0.72 * this.colophonSealProximity())
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.stripSwiper.changeIndex(0, !this.reduceMotion);
          })

        // Multi-photo posts show circular photo dots in RTL order (Pic 1 at far right);
        // Single-photo posts show ONLY the square seal!
        if (this.slides.length > 1) {
          ForEach(this.reversedSlides, (media: CatalogMediaItem, revIdx: number) => {
            Row()
              .width(8)
              .height(8)
              .borderRadius(4)
              .backgroundColor(this.palette.ink)
              .scale({
                x: 0.75 + 0.25 * this.photoDotProximity(revIdx + 1),
                y: 0.75 + 0.25 * this.photoDotProximity(revIdx + 1)
              })
              .opacity(0.20 + 0.65 * this.photoDotProximity(revIdx + 1))
              .onClick(() => {
                this.stripSwiper.changeIndex(revIdx + 1, !this.reduceMotion);
              })
          }, (media: CatalogMediaItem, revIdx: number) => `sdot_${media.id}_${revIdx}`)
        }
      }
      .height(22)
      .alignItems(VerticalAlign.Center)
    }
    .width('100%')
    .height(24)
  }

  @Builder
  StageMediaBlock() {
    Column({ space: 0 }) {
      if (this.slides.length > 0) {
        Swiper(this.stripSwiper) {
          // Visual Index 0 (Leftmost): Inline Vertical 题跋 Preview Page
          this.InlineColophonPreviewSlide(this.stageHeightVp())

          // Visual Indices 1..N (Reversed so Visual Index N = Rightmost = Pic 1!)
          ForEach(this.reversedSlides, (media: CatalogMediaItem, revIdx: number) => {
            this.ArtworkStageSlide(
              media,
              this.stageHeightVp(),
              revIdx === this.reversedSlides.length - 1
            )
          }, (media: CatalogMediaItem, revIdx: number) => `${this.item.target.id}_rtl_${media.id}_${revIdx}`)
        }
        .index(this.effectiveVisualIndex())
        .loop(false)
        .indicator(false)
        .cachedCount(1)
        .effectMode(EdgeEffect.Spring)
        .curve(resolveSmoothSpringCurve(this.reduceMotion))
        .duration(this.reduceMotion ? 0 : 260)
        .width('100%')
        .height(this.stageHeightVp())
        .onGestureSwipe((index: number, extraInfo: SwiperAnimationEvent) => {
          const w = Math.max(240, this.useWideFolioSpread ? Math.round(this.stageWidthVp * 0.56) : this.stageWidthVp);
          this.visualSwipeProgress = Math.max(0, Math.min(this.slides.length, index - extraInfo.currentOffset / w));
        })
        .onAnimationStart((_index: number, targetIndex: number) => {
          this.visualSwipeProgress = targetIndex;
        })
        .onChange((nextVisualIdx: number) => {
          this.currentVisualIndex = nextVisualIdx;
          this.visualSwipeProgress = nextVisualIdx;
          if (nextVisualIdx === 0) {
            ArtVennHaptics.trigger('selection_tick');
          }
        })

        this.RtlStripDotsRow()
      } else if (this.item.target.type === 'work') {
        this.WordsStageView()
      } else {
        ArtVennArtworkPlate({
          itemId: this.item.target.id,
          title: this.item.title,
          subtitle: this.catalogMetaSubtitle(),
          isDark: this.isDark,
          allowQaShowcase: this.qaShowcaseEnabled
        })
          .width('100%')
          .height(260)
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.onOpenItem(this.item, false, false);
          })
      }
    }
    .width('100%')
  }

  @Builder
  PostTypographyAndActions(sideSpread: boolean) {
    Column({ space: 6 }) {
      Text(this.item.title)
        .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
        .fontSize(HARMONY_TYPOGRAPHY.feedTitleFp)
        .lineHeight(32)
        .fontColor(this.palette.ink)
        .textShadow(ArtVennFontRegistry.computeHairlineShadow(HARMONY_TYPOGRAPHY.feedTitleFp, this.palette.ink))
        .maxLines(2)
        .textOverflow({ overflow: TextOverflow.Ellipsis })
        .width('100%')
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.onOpenItem(this.item, false, false);
        })

      if (this.catalogMetaSubtitle().length > 0) {
        Text(this.catalogMetaSubtitle())
          .fontFamily(ArtVennFontRegistry.resolveFamily('interface'))
          .fontSize(13)
          .fontColor(this.palette.inkSecond)
          .width('100%')
      }

      // Excerpt hidden for text-only Community posts because WordsStage already typesets it vertically
      if (this.cleanExcerptText().length > 0 && !(this.item.target.type === 'work' && this.slides.length === 0)) {
        Stack({ alignContent: Alignment.BottomEnd }) {
          Text(this.cleanExcerptText())
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(HARMONY_TYPOGRAPHY.feedExcerptFp)
            .lineHeight(25)
            .fontColor(this.palette.inkSecond)
            .maxLines(
              this.unfoldedFullText
                ? 100
                : (sideSpread ? 6 : (this.item.target.type === 'catalog' ? 2 : 3))
            )
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .width('100%')
            .padding({ top: 3 })

          if (!this.unfoldedFullText && this.isExcerptTruncatable()) {
            Row() {
              Text('全文')
                .fontSize(12)
                .fontWeight(FontWeight.Medium)
                .fontColor(this.palette.ink)
            }
            .padding({ left: 16, right: 2, top: 2, bottom: 2 })
            .linearGradient({
              direction: GradientDirection.Right,
              colors: [['#00' + this.palette.paper.slice(1), 0.0], [this.palette.paper, 0.38], [this.palette.paper, 1.0]]
            })
          }
        }
        .width('100%')
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          if (this.item.target.type === 'work') {
            if (this.isExcerptTruncatable()) {
              this.unfoldedFullText = !this.unfoldedFullText;
            } else {
              this.onOpenItem(this.item, false, false);
            }
          } else {
            this.onOpenItem(this.item, false, false);
          }
        })

        if (this.unfoldedFullText && this.item.target.type === 'work') {
          Row() {
            Blank()
            Text('收起')
              .fontSize(12)
              .fontWeight(FontWeight.Medium)
              .fontColor(this.palette.inkSecond)
              .padding({ left: 10, right: 4, top: 6, bottom: 4 })
              .onClick(() => {
                this.unfoldedFullText = false;
              })
          }
          .width('100%')
        }
      }

      // ActionRow: [喜欢] [题跋 -> scrolls to inline 题跋 preview!] [收藏] ... [分享]
      Row({ space: 0 }) {
        // 1. 喜欢
        Row({ space: 5 }) {
          SymbolGlyph(
            this.store.isItemLiked(this.item) ? $r('sys.symbol.heart_fill') : $r('sys.symbol.heart')
          )
            .fontSize(19)
            .fontColor([
              this.store.isItemLiked(this.item) ? this.palette.seal : this.palette.ink
            ])
          if (this.isSignedIn && this.store.likeCountFor(this.item) > 0) {
            Text(`${this.store.likeCountFor(this.item)}`)
              .fontSize(12)
              .fontColor(this.store.isItemLiked(this.item) ? this.palette.seal : this.palette.inkSecond)
          }
        }
        .constraintSize({ minWidth: 64, minHeight: 44 })
        .alignItems(VerticalAlign.Center)
        .onClick(async () => {
          if (!this.isSignedIn) {
            this.onRequireSignIn();
            return;
          }
          ArtVennHaptics.trigger('toggle_on');
          await this.store.toggleItemLike(this.item);
        })

        // 2. 题跋: scrolls strip right-to-left to inline 题跋 preview; if already there, opens full ColophonPage!
        Row({ space: 5 }) {
          SymbolGlyph($r('sys.symbol.ellipsis_message'))
            .fontSize(18)
            .fontColor([this.effectiveVisualIndex() === 0 && this.slides.length > 0 ? this.palette.seal : this.palette.ink])
          if (this.store.previewColophonTotalFor(this.item) > 0) {
            Text(`${this.store.previewColophonTotalFor(this.item)}`)
              .fontSize(12)
              .fontColor(this.palette.inkSecond)
          } else {
            Text('题跋')
              .fontSize(12)
              .fontColor(this.palette.inkSecond)
          }
        }
        .constraintSize({ minWidth: 64, minHeight: 44 })
        .alignItems(VerticalAlign.Center)
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          if (this.slides.length > 0 && this.effectiveVisualIndex() !== 0) {
            this.stripSwiper.changeIndex(0, !this.reduceMotion);
          } else {
            this.onOpenItem(this.item, true, false);
          }
        })

        // 3. 收藏 (never shows count in Discover per iOS v0.3)
        Row({ space: 5 }) {
          SymbolGlyph(
            this.store.isItemFavorited(this.item) ? $r('sys.symbol.star_fill') : $r('sys.symbol.star')
          )
            .fontSize(19)
            .fontColor([this.palette.ink])
        }
        .constraintSize({ minWidth: 56, minHeight: 44 })
        .alignItems(VerticalAlign.Center)
        .onClick(() => {
          ArtVennHaptics.trigger('toggle_on');
          this.onQuickFavorite(this.item);
        })

        Blank()

        // Far-right: 分享
        Row() {
          SymbolGlyph($r('sys.symbol.share'))
            .fontSize(18)
            .fontColor([this.palette.ink])
        }
        .width(44)
        .height(44)
        .justifyContent(FlexAlign.End)
        .alignItems(VerticalAlign.Center)
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.onQuickShare(this.item);
        })
      }
      .width('100%')
      .padding({ top: 4 })

      // Quiet date line below actions
      if (this.item.firstPublishedAt !== undefined && this.item.firstPublishedAt.length > 0) {
        Text(formatQuietFeedDate(this.item.firstPublishedAt))
          .fontSize(12)
          .fontColor(this.palette.inkThird)
      }
    }
    .width('100%')
    .padding({
      left: sideSpread ? 0 : this.effectiveSideMarginLeftVp(),
      right: sideSpread ? 0 : this.effectiveSideMarginRightVp(),
      top: sideSpread ? 4 : 8
    })
    .alignItems(HorizontalAlign.Start)
  }

  build() {
    if (this.useWideFolioSpread) {
      // Wide Tri-Fold / Tablet Museum Folio Spread (`左画右文`)
      Row({ space: 24 }) {
        Column() {
          this.StageMediaBlock()
        }
        .layoutWeight(56)

        Column({ space: 10 }) {
          this.PostHeaderView()
          this.PostTypographyAndActions(true)
        }
        .layoutWeight(44)
        .alignItems(HorizontalAlign.Start)
      }
      .width('100%')
      .padding({ left: this.effectiveSideMarginLeftVp(), right: this.effectiveSideMarginRightVp() })
      .alignItems(VerticalAlign.Top)
    } else {
      Column({ space: 0 }) {
        this.PostHeaderView()
        this.StageMediaBlock()
        this.PostTypographyAndActions(false)
      }
      .width('100%')
    }
  }
}

/**
 * Pure HarmonyOS 6 HDS Discover Feed fused with iOS v0.3 core ArtVenn interaction design:
 * - Calligraphy mode (1-col): `计白当黑` `36vp` pure whitespace rhythm on `Color.paper`,
 *   reversed-index physical RTL handscroll (`Pic 1` at rightmost -> unrolls leftward to
 *   real vertical `题跋` preview + two-swipe `"松手打开"`), `WordsStage` text-only vertical
 *   calligraphy posts, and inline `题跋` scroll trigger.
 * - Normal mode (2-col `AlbumFeed`): `16vp`-radius `WorkTile` waterfall masonry with
 *   `2/3 ... 4/3` edge-to-edge `CardFraming`, `ProvinceBadge`, and `16fp` Song captions.
 */
interface IndexedDiscoverTile {
  readonly item: DiscoverItem;
  readonly index: number;
  readonly topYVp: number;
  readonly bottomYVp: number;
}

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
  @Param isSignedIn: boolean = false;
  @Param currentAccountId: string = '';
  @Param personalizationOff: boolean = false;
  @Param stageWidthVp: number = 390;
  @Param initialScrollIndex: number = 0;
  @Param onScrollIndexChanged: (index: number) => void = () => {};
  @Param onOpenItem: (item: DiscoverItem, openColophon: boolean, startInscribe?: boolean) => void = () => {};
  @Param onOpenAuthor: (authorId: string) => void = () => {};
  @Param onQuickFavorite: (item: DiscoverItem) => void = () => {};
  @Param onQuickShare: (item: DiscoverItem) => void = () => {};
  @Param onToggleLayout: () => void = () => {};
  @Param onTogglePersonalization: (() => void) | undefined = undefined;
  @Param onOpenCatalogSearch: (() => void) | undefined = undefined;
  @Param onOpenSettings: () => void = () => {};
  @Param onOpenPrivacy: () => void = () => {};
  @Param onOpenComposer: () => void = () => {};
  @Param onRequireSignIn: () => void = () => {};
  @Param onEnableQaShowcase: (() => void) | undefined = undefined;

  @Local private interestSheetOpen: boolean = false;
  @Local private measuredWidthVp: number = 0;
  @Local private measuredHeightVp: number = 0;

  private readonly tabNavStack: NavPathStack = new NavPathStack();
  private readonly listScroller: Scroller = new Scroller();
  private readonly normalScroller: Scroller = new Scroller();
  private restoredScrollOnce: boolean = false;
  private pendingScrollTopMode: FeedLayoutPreference | '' = '';

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Computed
  get effectiveViewportWidthVp(): number {
    if (this.measuredWidthVp > 180) {
      return this.measuredWidthVp;
    }
    return this.stageWidthVp + ART_VENN_ADAPTIVE.sideMarginVp * 2;
  }

  @Computed
  get effectiveViewportHeightVp(): number {
    return this.measuredHeightVp > 240 ? this.measuredHeightVp : ART_VENN_ADAPTIVE.windowHeightVp;
  }

  @Computed
  get normalColumnCount(): number {
    return ART_VENN_ADAPTIVE.resolveGridColumns(this.effectiveViewportWidthVp, 2, 3, 4);
  }

  @Computed
  get normalColumnIndices(): number[] {
    const cols = this.normalColumnCount;
    if (cols === 4) {
      return [0, 1, 2, 3];
    }
    if (cols === 3) {
      return [0, 1, 2];
    }
    return [0, 1];
  }

  private effectiveLeftPadVp(): number {
    const leftCutout = ART_VENN_ADAPTIVE.useVerticalTabRail ? 0 : ART_VENN_WINDOW_INSETS.leftVp;
    return Math.max(ART_VENN_ADAPTIVE.sideMarginVp, leftCutout);
  }

  private effectiveRightPadVp(): number {
    return Math.max(ART_VENN_ADAPTIVE.sideMarginVp, ART_VENN_WINDOW_INSETS.rightVp);
  }

  @Computed
  get normalColumnWidthVp(): number {
    const cols = this.normalColumnCount;
    const availW = this.measuredWidthVp > 180
      ? Math.max(240, this.measuredWidthVp - this.effectiveLeftPadVp() - this.effectiveRightPadVp())
      : Math.max(240, this.stageWidthVp);
    const innerW = Math.max(240, availW - 12 * (cols - 1));
    return Math.max(120, Math.floor(innerW / cols));
  }

  @Computed
  get normalMasonryBuckets(): IndexedDiscoverTile[][] {
    const cols = this.normalColumnCount;
    const colW = this.normalColumnWidthVp;
    const gridStartYVp = ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 4;
    const heights: number[] = [];
    const buckets: IndexedDiscoverTile[][] = [];
    for (let c = 0; c < cols; c++) {
      heights.push(0);
      buckets.push([]);
    }
    for (let i = 0; i < this.store.items.length; i++) {
      const it = this.store.items[i];
      const estH = this.clampCardFramingHeight(colW, it.media) + 62;
      let shortest = 0;
      for (let c = 1; c < cols; c++) {
        if (heights[c] < heights[shortest]) {
          shortest = c;
        }
      }
      const topY = gridStartYVp + heights[shortest];
      buckets[shortest].push({ item: it, index: i, topYVp: topY, bottomYVp: topY + estH });
      heights[shortest] += estH + 12;
    }
    return buckets;
  }

  private normalColumnTiles(colIdx: number): IndexedDiscoverTile[] {
    const buckets = this.normalMasonryBuckets;
    return colIdx >= 0 && colIdx < buckets.length ? buckets[colIdx] : [];
  }

  private syncNormalModePassedCards(): void {
    const yOff = this.normalScroller.currentOffset()?.yOffset ?? 0;
    if (yOff <= 0) {
      return;
    }
    let highestPassed = -1;
    const buckets = this.normalMasonryBuckets;
    for (let c = 0; c < buckets.length; c++) {
      const col = buckets[c];
      for (let i = 0; i < col.length; i++) {
        if (col[i].bottomYVp <= yOff) {
          this.store.markCardPassed(col[i].index);
          if (col[i].index > highestPassed) {
            highestPassed = col[i].index;
          }
        }
      }
    }
    if (highestPassed >= 0) {
      this.onScrollIndexChanged(highestPassed + 1);
    }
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

  private clampCardFramingHeight(colWidthVp: number, media: CatalogMediaItem | undefined): number {
    if (media === undefined || media.width <= 0 || media.height <= 0) {
      return Math.round(colWidthVp * 1.15);
    }
    const rawRatio = media.height / media.width;
    const clampedRatio = Math.max(2 / 3, Math.min(4 / 3, rawRatio));
    return Math.round(colWidthVp * clampedRatio);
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
  SingleDiscoverTopBar() {
    // Single Unified Top Bar (ArtVenn v0.3 §A.1): Leading `发现 ▾` menu + Trailing `🔍` & Prominent Seal-Red `+`
    Column({ space: 0 }) {
      Row({ space: 8 }) {
        Row({ space: 5 }) {
          Text('发现')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(24)
            .fontColor(this.palette.ink)
            .textShadow(ArtVennFontRegistry.computeHairlineShadow(24, this.palette.ink))
          SymbolGlyph($r('sys.symbol.chevron_down'))
            .fontSize(13)
            .fontColor([this.palette.inkSecond])
            .margin({ top: 3 })
        }
        .height(40)
        .padding({ right: 8 })
        .alignItems(VerticalAlign.Center)
        .bindMenu([
          {
            value: this.feedLayout === 'calligraphy' ? '✓ 书法模式（自右向左横卷）' : '书法模式（自右向左横卷）',
            action: () => {
              if (this.feedLayout !== 'calligraphy') {
                ArtVennHaptics.trigger('selection_tick');
                this.pendingScrollTopMode = 'calligraphy';
                this.onToggleLayout();
              }
            }
          },
          {
            value: this.feedLayout === 'normal'
              ? (this.normalColumnCount > 2 ? '✓ 正常模式（多列览图）' : '✓ 正常模式（双列览图）')
              : (this.normalColumnCount > 2 ? '正常模式（多列览图）' : '正常模式（双列览图）'),
            action: () => {
              if (this.feedLayout !== 'normal') {
                ArtVennHaptics.trigger('selection_tick');
                this.pendingScrollTopMode = 'normal';
                this.onToggleLayout();
              }
            }
          },
          {
            value: !this.personalizationOff ? '✓ 个性化推荐' : '开启个性化推荐',
            action: () => {
              if (this.onTogglePersonalization !== undefined) {
                ArtVennHaptics.trigger('toggle_on');
                this.onTogglePersonalization();
              }
            }
          },
          {
            value: '兴趣方向…',
            action: () => {
              ArtVennHaptics.trigger('selection_tick');
              this.store.ensureInterestOptionsLoaded();
              this.interestSheetOpen = true;
            }
          }
        ])

        Blank()

        HdsCircularIconButton({
          symbol: $r('sys.symbol.magnifyingglass'),
          label: '搜索碑帖',
          isDark: this.isDark,
          highContrast: this.highContrast,
          buttonSizeVp: 36,
          iconSizeFp: 17,
          onTap: () => {
            if (this.onOpenCatalogSearch !== undefined) {
              this.onOpenCatalogSearch();
            }
          }
        })

        HdsCircularIconButton({
          symbol: $r('sys.symbol.plus'),
          label: '发布作品',
          isDark: this.isDark,
          highContrast: this.highContrast,
          prominent: true,
          buttonSizeVp: 36,
          iconSizeFp: 17,
          onTap: () => {
            this.onOpenComposer();
          }
        })
      }
      .width('100%')
      .padding({
        left: this.effectiveLeftPadVp(),
        right: this.effectiveRightPadVp(),
        top: ART_VENN_WINDOW_INSETS.topBarPadVp,
        bottom: 4
      })
      .backgroundColor(this.highContrast ? this.palette.paper : (this.isDark ? '#F024231F' : '#F2F4F0E6'))

      // Soft 8vp HeldPaper scroll edge fade (no hard top divider rule!)
      Row()
        .width('100%')
        .height(8)
        .linearGradient({
          angle: 180,
          colors: [
            [this.isDark ? '#8824231F' : '#88F4F0E6', 0.0],
            [this.isDark ? '#0024231F' : '#00F4F0E6', 1.0]
          ]
        })
        .hitTestBehavior(HitTestMode.None)
    }
    .width('100%')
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
          this.onOpenItem(item, false, false);
        })
      MenuItem({
        symbolStartIcon: new SymbolGlyphModifier($r('sys.symbol.star')).fontColor([this.palette.seal]),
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
  InterestPickerBody() {
    Column({ space: 14 }) {
      Row() {
        Text('兴趣方向')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(20)
          .fontColor(this.palette.ink)
          .layoutWeight(1)

        if (!this.interestSheetOpen) {
          Text('略过')
            .fontSize(13)
            .fontColor(this.palette.inkThird)
            .padding({ left: 8, right: 4, top: 4, bottom: 4 })
            .onClick(() => {
              this.store.dismissInterestCard();
            })
        }
      }
      .width('100%')

      Text('选择至多 12 项偏好的门类、时代或书体，保存在当前设备。')
        .fontSize(13)
        .fontColor(this.palette.inkSecond)
        .width('100%')

      Flex({ wrap: FlexWrap.Wrap }) {
        ForEach(this.store.interestOptions, (option: DiscoverInterestOption) => {
          Text(option.label)
            .fontSize(13)
            .fontWeight(this.isInterestSelected(option) ? FontWeight.Medium : FontWeight.Normal)
            .fontColor(this.isInterestSelected(option) ? this.palette.onSeal : this.palette.ink)
            .padding({ left: 14, right: 14, top: 8, bottom: 8 })
            .margin({ right: 8, bottom: 8 })
            .borderRadius(10)
            .backgroundColor(this.isInterestSelected(option) ? this.palette.seal : this.palette.grouped)
            .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.95 })
            .onClick(() => {
              ArtVennHaptics.trigger('toggle_on');
              this.store.toggleInterest(option.dimension as InterestDimension, option.value);
            })
        }, (option: DiscoverInterestOption) => `${option.dimension}:${option.value}`)
      }
      .width('100%')

      Flex({ wrap: FlexWrap.Wrap, alignItems: ItemAlign.Center }) {
        Button('按此偏好更新发现')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.seal)
          .fontColor(this.palette.onSeal)
          .fontSize(14)
          .height(40)
          .margin({ right: 12, bottom: 4 })
          .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.96 })
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.interestSheetOpen = false;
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
        .constraintSize({ minHeight: 40 })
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
  }

  @Builder
  InterestSheetBuilder() {
    Scroll() {
      Column() {
        this.InterestPickerBody()
      }
      .padding({
        left: ART_VENN_ADAPTIVE.sideMarginVp,
        right: ART_VENN_ADAPTIVE.sideMarginVp,
        top: 8,
        bottom: Math.max(32, ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 24)
      })
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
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
    .padding({ top: 18, bottom: bottomClearanceVp })
    .alignItems(HorizontalAlign.Center)
  }

  @Builder
  NormalWorkTileCard(entry: IndexedDiscoverTile) {
    Column({ space: 0 }) {
      Stack({ alignContent: Alignment.TopEnd }) {
        if (entry.item.media !== undefined && this.resolveImageSrc(entry.item.media, 540).length > 0) {
          Image(this.resolveImageSrc(entry.item.media, 540))
            .width('100%')
            .height('100%')
            .objectFit(ImageFit.Cover)
            .backgroundColor(entry.item.media.placeholderColor ?? this.palette.slot)
        } else {
          ArtVennArtworkPlate({
            itemId: entry.item.target.id,
            mediaId: entry.item.media?.id ?? '',
            title: entry.item.title,
            subtitle: entry.item.periodLabel ?? '',
            isDark: this.isDark,
            allowQaShowcase: this.qaShowcaseEnabled
          })
            .width('100%')
            .height('100%')
        }

        if (entry.item.target.type === 'catalog' && formatProvinceStageBadge(entry.item.province).length > 0) {
          Text(formatProvinceStageBadge(entry.item.province))
            .fontSize(10.5)
            .fontWeight(FontWeight.Medium)
            .fontColor('#F4F0E6')
            .padding({ left: 8, right: 8, top: 3, bottom: 3 })
            .borderRadius(10)
            .backgroundColor('#A81A1917')
            .margin({ top: 8, right: 8 })
        }
      }
      .width('100%')
      .height(this.clampCardFramingHeight(this.normalColumnWidthVp, entry.item.media))
      .clip(true)

      Column({ space: 4 }) {
        Text(entry.item.title)
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(16)
          .fontColor(this.palette.ink)
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .width('100%')

        Text(
          entry.item.target.type === 'work'
            ? (entry.item.contributors.length > 0 ? entry.item.contributors[0].name : '书友')
            : ([entry.item.periodLabel ?? '', entry.item.scriptStyle ?? ''].filter((s: string) => s.length > 0).join(' · '))
        )
          .fontSize(11.5)
          .fontColor(this.palette.inkSecond)
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .width('100%')
      }
      .width('100%')
      .padding({ left: 12, right: 12, top: 9, bottom: 12 })
    }
    .width('100%')
    .borderRadius(16)
    .clip(true)
    .backgroundColor(this.palette.raised)
    .border({ width: 0.6, color: this.palette.borderRule })
    .renderGroup(true)
    .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.97 })
    .onClick(() => {
      ArtVennHaptics.trigger('selection_tick');
      this.onOpenItem(entry.item, false, false);
    })
    .bindContextMenu(this.CardQuickMenu(entry.item), ResponseType.LongPress)
  }

  @Builder
  NormalModeGrid() {
    // Deterministic N-Column (`2` folded / `3` unfolded md / `4` wide lg) `AlbumFeed` inside full-bleed `Scroll`
    Scroll(this.normalScroller) {
      Column({ space: 8 }) {
        Row({ space: 12 }) {
          ForEach(
            this.normalColumnIndices,
            (colIdx: number) => {
              Column({ space: 12 }) {
                ForEach(
                  this.normalColumnTiles(colIdx),
                  (entry: IndexedDiscoverTile) => {
                    this.NormalWorkTileCard(entry)
                  },
                  (entry: IndexedDiscoverTile) => `nmc${colIdx}_${entry.item.target.type}:${entry.item.target.id}_${entry.index}`
                )
              }
              .layoutWeight(1)
              .clip(true)
            },
            (colIdx: number) => `disc_col_${this.normalColumnCount}_${colIdx}`
          )
        }
        .width('100%')
        .padding({
          left: this.effectiveLeftPadVp(),
          right: this.effectiveRightPadVp()
        })
        .alignItems(VerticalAlign.Top)

        if (this.store.interestCardVisible) {
          Column() {
            this.InterestPickerBody()
          }
          .padding({
            left: this.effectiveLeftPadVp(),
            right: this.effectiveRightPadVp(),
            top: 8
          })
          .width('100%')
        }

        this.FeedFooter(ART_VENN_WINDOW_INSETS.floatingTabClearanceVp)
      }
      .width('100%')
      .padding({ top: ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 4 })
    }
    .edgeEffect(EdgeEffect.Spring)
    .scrollBar(BarState.Off)
    .align(Alignment.Top)
    .width('100%')
    .height('100%')
    .onAppear(() => {
      if (this.pendingScrollTopMode === 'normal') {
        this.pendingScrollTopMode = '';
        this.normalScroller.scrollEdge(Edge.Top);
        return;
      }
      if (!this.restoredScrollOnce && this.initialScrollIndex > 0 && this.initialScrollIndex < this.store.items.length) {
        this.restoredScrollOnce = true;
        const buckets = this.normalMasonryBuckets;
        for (let c = 0; c < buckets.length; c++) {
          for (let i = 0; i < buckets[c].length; i++) {
            if (buckets[c][i].index === this.initialScrollIndex) {
              this.normalScroller.scrollTo({ xOffset: 0, yOffset: Math.max(0, buckets[c][i].topYVp - 72) });
              return;
            }
          }
        }
      }
    })
    .onScrollStop(() => {
      this.syncNormalModePassedCards();
    })
    .onReachEnd(() => {
      this.syncNormalModePassedCards();
      this.store.loadNextPage();
    })
  }

  build() {
    Stack({ alignContent: Alignment.TopStart }) {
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
        .padding({ left: 20, right: 20, top: ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 8, bottom: ART_VENN_WINDOW_INSETS.floatingTabClearanceVp })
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
        .padding({ left: 20, right: 20, top: ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 8, bottom: ART_VENN_WINDOW_INSETS.floatingTabClearanceVp })
        .justifyContent(FlexAlign.Center)
      } else {
        Refresh({ refreshing: this.store.refreshing }) {
          if (this.feedLayout === 'normal') {
            this.NormalModeGrid()
          } else {
            // 书法模式: `计白当黑` `28vp` pure whitespace between posts on `Color.paper`, max width 700vp.
            // Content starts directly beneath the single unified top bar and glides behind its frosted scroll edge!
            List({ space: 28, scroller: this.listScroller }) {
              ForEach(this.store.items, (item: DiscoverItem, idx: number) => {
                ListItem() {
                  Column({ space: 24 }) {
                    DiscoverCalligraphyPostRow({
                      item: item,
                      store: this.store,
                      backendOrigin: this.backendOrigin,
                      allowLoopbackHttp: this.allowLoopbackHttp,
                      isDark: this.isDark,
                      highContrast: this.highContrast,
                      reduceMotion: this.reduceMotion,
                      qaShowcaseEnabled: this.qaShowcaseEnabled,
                      isSignedIn: this.isSignedIn,
                      currentAccountId: this.currentAccountId,
                      stageWidthVp: Math.min(this.effectiveViewportWidthVp, this.effectiveViewportWidthVp >= 800 ? 960 : 600),
                      viewportHeightVp: this.effectiveViewportHeightVp,
                      useWideFolioSpread: this.effectiveViewportWidthVp >= 800,
                      onOpenItem: (it: DiscoverItem, openCol: boolean, startInsc?: boolean) => {
                        this.onOpenItem(it, openCol, startInsc);
                      },
                      onOpenAuthor: this.onOpenAuthor,
                      onQuickFavorite: this.onQuickFavorite,
                      onQuickShare: this.onQuickShare,
                      onRequireSignIn: this.onRequireSignIn
                    })

                    if (idx === INTEREST_CARD_AFTER_INDEX && this.store.interestCardVisible) {
                      Column() {
                        this.InterestPickerBody()
                      }
                      .padding({
                        left: this.effectiveLeftPadVp(),
                        right: this.effectiveRightPadVp()
                      })
                    }
                  }
                  .width('100%')
                  .padding({ top: idx === 0 ? ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 4 : 0 })
                  .constraintSize({ maxWidth: this.effectiveViewportWidthVp >= 800 ? 960 : 600 })
                  .bindContextMenu(this.CardQuickMenu(item), ResponseType.LongPress)
                }
                .width('100%')
                .align(Alignment.Top)
              }, (item: DiscoverItem, idx: number) => `${item.target.type}:${item.target.id}_${idx}`)

              ListItem() {
                this.FeedFooter(ART_VENN_WINDOW_INSETS.floatingTabClearanceVp)
              }
            }
            .width('100%')
            .height('100%')
            .cachedCount(3)
            .edgeEffect(EdgeEffect.Spring)
            .scrollBar(BarState.Off)
            .onAppear(() => {
              if (this.pendingScrollTopMode === 'calligraphy') {
                this.pendingScrollTopMode = '';
                this.listScroller.scrollEdge(Edge.Top);
                return;
              }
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

      this.SingleDiscoverTopBar()
    }
    .bindSheet($$this.interestSheetOpen, this.InterestSheetBuilder(), {
      detents: [SheetSize.MEDIUM, SheetSize.LARGE],
      preferType: ART_VENN_ADAPTIVE.sheetPreferType,
      enableHoverMode: true,
      hoverModeArea: HoverModeAreaType.BOTTOM_SCREEN,
      title: { title: '兴趣方向' },
      backgroundColor: this.palette.paper,
      dragBar: true,
      onDisappear: () => {
        this.interestSheetOpen = false;
      }
    })
    .width('100%')
    .height('100%')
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
