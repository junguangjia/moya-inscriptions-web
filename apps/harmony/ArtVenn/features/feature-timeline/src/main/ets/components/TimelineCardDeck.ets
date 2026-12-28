import {
  ART_VENN_ADAPTIVE,
  ART_VENN_WINDOW_INSETS,
  ArtVennArtworkPlate,
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HDS_CARD_RADIUS_VP,
  HarmonyPalette,
  resolveHarmonyPalette,
  resolveSmoothSpringCurve
} from '@artvenn/design-system';
import {
  PublishedWorkItem,
  TimelineEntry
} from '@artvenn/core-model';
import {
  timelineEntryDateText,
  timelineEraInfo,
  timelineEraOf,
  timelinePostCountText
} from '../model/TimelineDynastyModel';
import { TimelineStore } from '../state/TimelineStore';

/** Mounted fan card rotation angle per ArtVenn Timeline EntryDeck matrix (9 degrees). */
export const TIMELINE_DECK_FAN_DEGREES: number = 9;

interface PhysicalDeckSlide {
  readonly visualIndex: number;
  readonly logicalEntryIndex: number;
  readonly entry: TimelineEntry;
}

/**
 * Frosted-paper `装裱` (`Mount`) Entry Card Deck (`EntryDeck` — Section F.4 / ArtVenn v0.3):
 * - Translucent frosted Xuan-paper overlay (`backdropBlur(22)`) keeping Timeline context underneath.
 * - Ordered **RTL in 书法模式** (physical reversed-index `Swiper`, 1 card per flick + `.selection` haptic)
 *   and LTR in 正常模式, with interactive `-9°` 3D tilt on off-center neighbors.
 * - Each `Mount` is a `22vp` `Color.raised` card (`20vp` mat border) framing a **`3:4` inner window**
 *   (`8vp` corner radius) showing 100% uncropped `WholeWork` + 1-line Song caption + community posts.
 * - Footer: monospaced `"1 / N"` counter + prominent seal-red `+ 发布` capsule.
 */
@ComponentV2
export struct TimelineCardDeck {
  @Param @Require store: TimelineStore;
  @Param calligraphyMode: boolean = true;
  @Param isDark: boolean = false;
  @Param reduceMotion: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param resolveMediaUrl: (rawSrc: string) => string = (s: string) => s;
  @Param onOpenCatalog: (catalogId: string, titleHint: string) => void = () => {};
  @Param onOpenWork: (workId: string, titleHint: string) => void = () => {};
  @Param onPostToTimelineEntry: (entryId: string, entryTitle: string) => void = () => {};

  @Local private measuredWidthVp: number = 0;
  @Local private liveScrollPositionVp: number = -1;
  private readonly deckSwiperController: SwiperController = new SwiperController();

  @Monitor('calligraphyMode', 'store.deckIndex', 'store.deckEntries.length')
  onDeckProjectionChanged(): void {
    this.liveScrollPositionVp = -1;
    if (this.store.deckEntries.length > 0) {
      try {
        this.deckSwiperController.changeIndex(this.activeVisualIndex, false);
      } catch {
        // Safe before Swiper mounts
      }
    }
  }

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Computed
  get deckSideMarginVp(): number {
    const w = this.measuredWidthVp > 180 ? this.measuredWidthVp : ART_VENN_ADAPTIVE.contentWidthVp;
    if (w >= 580) {
      // Keep each mounted card around 380–420vp on unfolded foldables so flanking 9° cards peek symmetrically!
      return Math.max(48, Math.round((w - Math.min(420, w * 0.62)) / 2));
    }
    return 22;
  }

  /**
   * In 书法模式, places entries in reversed physical order so Card 0 stands at the rightmost end
   * and flicking right-to-left advances chronologically through time!
   */
  @Computed
  get physicalSlides(): PhysicalDeckSlide[] {
    const total = this.store.deckEntries.length;
    const slides: PhysicalDeckSlide[] = [];
    if (this.calligraphyMode) {
      for (let v = 0; v < total; v++) {
        const logical = total - 1 - v;
        slides.push({
          visualIndex: v,
          logicalEntryIndex: logical,
          entry: this.store.deckEntries[logical]
        });
      }
    } else {
      for (let v = 0; v < total; v++) {
        slides.push({
          visualIndex: v,
          logicalEntryIndex: v,
          entry: this.store.deckEntries[v]
        });
      }
    }
    return slides;
  }

  @Computed
  get activeVisualIndex(): number {
    const total = this.store.deckEntries.length;
    if (total === 0) {
      return 0;
    }
    return this.calligraphyMode
      ? Math.max(0, total - 1 - this.store.deckIndex)
      : this.store.deckIndex;
  }

  private headerMetaLine(entry: TimelineEntry): string {
    const parts: string[] = [];
    const when = timelineEntryDateText(entry);
    if (when !== null && when.length > 0) {
      parts.push(when);
    }
    if (entry.province !== null && entry.province.length > 0) {
      parts.push(entry.province);
    }
    if (entry.holder !== null && entry.holder.length > 0) {
      parts.push(entry.holder);
    }
    return parts.join(' · ');
  }

  private slideDeltaFromCenter(slide: PhysicalDeckSlide): number {
    const center = this.liveScrollPositionVp >= 0 ? this.liveScrollPositionVp : this.activeVisualIndex;
    return Math.max(-1.2, Math.min(1.2, slide.visualIndex - center));
  }

  private cardTiltAngle(slide: PhysicalDeckSlide): number {
    if (this.reduceMotion) {
      return 0;
    }
    const delta = this.slideDeltaFromCenter(slide);
    return Math.round(delta * TIMELINE_DECK_FAN_DEGREES * 10) / 10;
  }

  private cardScale(slide: PhysicalDeckSlide): number {
    if (this.reduceMotion) {
      return 1.0;
    }
    const absDelta = Math.min(1, Math.abs(this.slideDeltaFromCenter(slide)));
    return Math.round((1.0 - absDelta * 0.07) * 1000) / 1000;
  }

  private cardOpacity(slide: PhysicalDeckSlide): number {
    if (this.reduceMotion) {
      return 1.0;
    }
    const absDelta = Math.min(1, Math.abs(this.slideDeltaFromCenter(slide)));
    return Math.round((1.0 - absDelta * 0.24) * 100) / 100;
  }

  @Builder
  MountedEntryCard(slide: PhysicalDeckSlide) {
    Scroll() {
      Column({ space: 14 }) {
        // 3:4 Inner Mounted Window (`装裱`) showing WholeWork or vertical EntryFacts slip
        Stack({ alignContent: Alignment.Center }) {
          if (slide.entry.media !== null) {
            if (this.resolveMediaUrl(slide.entry.media.src).length > 0) {
              Image(this.resolveMediaUrl(slide.entry.media.src))
                .width('100%')
                .height('100%')
                .objectFit(ImageFit.Contain)
                .backgroundColor(this.palette.mat)
            } else {
              ArtVennArtworkPlate({
                itemId: slide.entry.catalogId ?? slide.entry.id,
                mediaId: slide.entry.id,
                title: slide.entry.fullTitle,
                subtitle: timelineEraInfo(timelineEraOf(slide.entry.chapter, slide.entry.polity)).name,
                isDark: this.isDark,
                allowQaShowcase: this.qaShowcaseEnabled
              })
                .width('100%')
                .height('100%')
            }
          } else {
            // Vertical Song EntryFacts slip when 0 images exist
            Row({ space: 18 }) {
              if (slide.entry.holder !== null) {
                Text(slide.entry.holder)
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(14)
                  .lineHeight(20)
                  .fontColor(this.palette.inkThird)
                  .width(20)
              }
              if (timelineEntryDateText(slide.entry) !== null) {
                Text(timelineEntryDateText(slide.entry)!)
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(15)
                  .lineHeight(22)
                  .fontColor(this.palette.inkSecond)
                  .width(22)
              }
              Text(slide.entry.fullTitle)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(20)
                .lineHeight(28)
                .fontColor(this.palette.ink)
                .width(28)
            }
            .padding(24)
            .justifyContent(FlexAlign.Center)
          }
        }
        .width('100%')
        .aspectRatio(0.75)
        .constraintSize({ maxHeight: 316 })
        .borderRadius(8)
        .clip(true)
        .backgroundColor(this.palette.mat)
        .onClick(() => {
          if (slide.entry.catalogId !== null) {
            ArtVennHaptics.trigger('selection_tick');
            this.store.closeCardDeck();
            this.onOpenCatalog(slide.entry.catalogId, slide.entry.fullTitle);
          }
        })

        // 1-line 14fp Song caption beneath mounted window
        Row({ space: 8 }) {
          Text(`馆藏 · ${slide.entry.fullTitle}`)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(14)
            .fontColor(this.palette.inkSecond)
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .layoutWeight(1)

          if (slide.entry.catalogId !== null) {
            Text('展卷 ›')
              .fontSize(13)
              .fontWeight(FontWeight.Medium)
              .fontColor(this.palette.seal)
              .onClick(() => {
                if (slide.entry.catalogId !== null) {
                  ArtVennHaptics.trigger('selection_tick');
                  this.store.closeCardDeck();
                  this.onOpenCatalog(slide.entry.catalogId, slide.entry.fullTitle);
                }
              })
          }
        }
        .width('100%')

        // Associated community posts on this timeline node
        if (slide.logicalEntryIndex === this.store.deckIndex) {
          Column({ space: 8 }) {
            Divider().color(this.palette.borderRule)
            Row() {
              Text(
                timelinePostCountText(Math.max(this.store.deckPostsTotal, this.store.postCountFor(slide.entry.id))) ?? '书友临习与考记'
              )
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(15)
                .fontColor(this.palette.ink)
                .layoutWeight(1)
              if (this.store.deckPostsLoading) {
                LoadingProgress().width(14).height(14).color(this.palette.seal)
              }
            }
            .width('100%')

            if (this.store.deckPostsError.length > 0) {
              Row({ space: 8 }) {
                Text(this.store.deckPostsError)
                  .fontSize(12)
                  .fontColor(this.palette.inkThird)
                  .layoutWeight(1)
                Text('重试')
                  .fontSize(12)
                  .fontColor(this.palette.seal)
                  .onClick(() => {
                    this.store.loadDeckEntryPosts(slide.entry.id, true);
                  })
              }
              .width('100%')
            } else if (!this.store.deckPostsLoading && this.store.deckPosts.length === 0) {
              Text('此词条暂未关联书友帖子，点下方「+ 发布」可关联临习或考记。')
                .fontSize(12)
                .lineHeight(18)
                .fontColor(this.palette.inkThird)
                .width('100%')
            } else {
              ForEach(this.store.deckPosts.slice(), (work: PublishedWorkItem) => {
                Row({ space: 10 }) {
                  if (work.coverSrc !== undefined && this.resolveMediaUrl(work.coverSrc).length > 0) {
                    Image(this.resolveMediaUrl(work.coverSrc))
                      .width(44)
                      .height(56)
                      .borderRadius(6)
                      .objectFit(ImageFit.Cover)
                      .backgroundColor(this.palette.mat)
                  } else if (this.qaShowcaseEnabled) {
                    ArtVennArtworkPlate({
                      itemId: work.id,
                      mediaId: work.coverMediaId ?? '',
                      title: work.title,
                      subtitle: '',
                      isDark: this.isDark,
                      allowQaShowcase: this.qaShowcaseEnabled
                    })
                      .width(44)
                      .height(56)
                      .borderRadius(6)
                      .clip(true)
                  }

                  Column({ space: 3 }) {
                    Text(work.title.length > 0 ? work.title : '无题作品')
                      .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                      .fontSize(14)
                      .fontColor(this.palette.ink)
                      .maxLines(1)
                      .textOverflow({ overflow: TextOverflow.Ellipsis })
                    Text(work.authorStudioName !== undefined ? `${work.authorName} · ${work.authorStudioName}` : work.authorName)
                      .fontSize(12)
                      .fontColor(this.palette.inkThird)
                  }
                  .alignItems(HorizontalAlign.Start)
                  .layoutWeight(1)

                  SymbolGlyph($r('sys.symbol.chevron_right'))
                    .fontSize(13)
                    .fontColor([this.palette.inkThird])
                }
                .width('100%')
                .padding({ left: 10, right: 10, top: 7, bottom: 7 })
                .borderRadius(10)
                .backgroundColor(this.palette.grouped)
                .onClick(() => {
                  ArtVennHaptics.trigger('selection_tick');
                  this.store.closeCardDeck();
                  this.onOpenWork(work.id, work.title);
                })
              }, (work: PublishedWorkItem) => `deck_post_${work.id}`)

              if (this.store.hasMoreDeckPosts()) {
                Button(this.store.deckPostsLoading ? '载入中…' : '更多帖子')
                  .type(ButtonType.Capsule)
                  .backgroundColor(this.palette.grouped)
                  .fontColor(this.palette.ink)
                  .fontSize(12)
                  .height(34)
                  .width('100%')
                  .enabled(!this.store.deckPostsLoading)
                  .onClick(() => {
                    this.store.loadDeckEntryPosts(slide.entry.id, false);
                  })
              }
            }
          }
          .width('100%')
        }
      }
      .padding(20)
    }
    .edgeEffect(EdgeEffect.Spring)
    .scrollBar(BarState.Off)
    .width('100%')
    .height('100%')
    .borderRadius(HDS_CARD_RADIUS_VP)
    .clip(true)
    .backgroundColor(this.palette.raised)
    .border({ width: 0.8, color: this.palette.borderStrong })
    .renderGroup(true)
    .scale({ x: this.cardScale(slide), y: this.cardScale(slide) })
    .rotate({ y: 1, angle: this.cardTiltAngle(slide), perspective: 800 })
    .opacity(this.cardOpacity(slide))
  }

  build() {
    Column() {
      // Top Header on Frosted Paper: ✕ + Active Entry Title & Stamps + Metadata
      Row({ space: 12 }) {
        Row() {
          SymbolGlyph($r('sys.symbol.xmark'))
            .fontSize(18)
            .fontColor([this.palette.ink])
        }
        .width(44)
        .height(44)
        .justifyContent(FlexAlign.Center)
        .borderRadius(22)
        .backgroundColor(this.palette.raised)
        .border({ width: 0.5, color: this.palette.borderRule })
        .accessibilityText('关闭卡片组')
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.store.closeCardDeck();
        })

        if (this.store.activeDeckEntry() !== undefined) {
          Column({ space: 3 }) {
            Row({ space: 6 }) {
              Text(this.store.activeDeckEntry()!.title)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(24)
                .fontColor(this.palette.ink)
                .maxLines(1)
                .textOverflow({ overflow: TextOverflow.Ellipsis })
                .flexShrink(1)

              if (this.store.activeDeckEntry()!.disputed) {
                Text('异说')
                  .fontSize(10)
                  .fontColor(this.palette.seal)
                  .padding({ left: 6, right: 6, top: 2, bottom: 2 })
                  .borderRadius(HARMONY_RADII.sealStampVp)
                  .backgroundColor(this.palette.sealWash)
              } else if (this.store.activeDeckEntry()!.precision === 'multi') {
                Text('多期')
                  .fontSize(10)
                  .fontColor(this.palette.inkSecond)
                  .padding({ left: 6, right: 6, top: 2, bottom: 2 })
                  .borderRadius(HARMONY_RADII.sealStampVp)
                  .backgroundColor(this.palette.slot)
              }
            }
            .width('100%')

            if (this.headerMetaLine(this.store.activeDeckEntry()!).length > 0) {
              Text(this.headerMetaLine(this.store.activeDeckEntry()!))
                .fontSize(12)
                .fontColor(this.palette.inkSecond)
                .maxLines(1)
                .textOverflow({ overflow: TextOverflow.Ellipsis })
                .width('100%')
            }
          }
          .layoutWeight(1)
          .alignItems(HorizontalAlign.Start)
        }
      }
      .width('100%')
      .padding({
        left: Math.max(ART_VENN_ADAPTIVE.sideMarginVp, ART_VENN_WINDOW_INSETS.leftVp),
        right: Math.max(ART_VENN_ADAPTIVE.sideMarginVp, ART_VENN_WINDOW_INSETS.rightVp),
        top: ART_VENN_WINDOW_INSETS.topBarPadVp + 2,
        bottom: 8
      })

      // 1-Card-Per-Flick Mounted Deck Swiper (RTL in 书法模式, LTR in 正常模式)
      if (this.physicalSlides.length > 0) {
      Swiper(this.deckSwiperController) {
        ForEach(this.physicalSlides, (slide: PhysicalDeckSlide) => {
          Column() {
            this.MountedEntryCard(slide)
          }
          .width('100%')
          .height('100%')
          .padding({ left: 6, right: 6, top: 4, bottom: 8 })
        }, (slide: PhysicalDeckSlide) => `deck_slide_${slide.entry.id}_${this.calligraphyMode ? 'rtl' : 'ltr'}`)
      }
      .index(this.activeVisualIndex)
      .loop(false)
      .indicator(false)
      .cachedCount(2)
      .itemSpace(14)
      .prevMargin(this.deckSideMarginVp)
      .nextMargin(this.deckSideMarginVp)
      .effectMode(EdgeEffect.Spring)
      .curve(resolveSmoothSpringCurve(this.reduceMotion))
      .duration(this.reduceMotion ? 0 : 280)
      .onContentDidScroll((selectedIndex: number, index: number, position: number, _mainAxisLength: number) => {
        if (!this.reduceMotion && index === selectedIndex && Number.isFinite(position) && this.physicalSlides.length > 0) {
          this.liveScrollPositionVp = Math.max(0, Math.min(this.physicalSlides.length - 1, selectedIndex - position));
        }
      })
      .onChange((visualIdx: number) => {
        this.liveScrollPositionVp = visualIdx;
        const total = this.store.deckEntries.length;
        const logicalIdx = this.calligraphyMode ? (total - 1 - visualIdx) : visualIdx;
        if (logicalIdx >= 0 && logicalIdx < total && logicalIdx !== this.store.deckIndex) {
          ArtVennHaptics.trigger('selection_tick');
          this.store.selectDeckIndex(logicalIdx);
        }
      })
      .width('100%')
      .layoutWeight(1)
      } else {
        Blank().layoutWeight(1)
      }

      // Bottom Footer: Monospaced Counter + Seal-Red `+ 发布` Capsule
      Row({ space: 14 }) {
        Text(
          this.store.deckEntries.length > 0
            ? `${this.store.deckIndex + 1} / ${this.store.deckEntries.length}`
            : '0 / 0'
        )
          .fontSize(14)
          .fontWeight(FontWeight.Medium)
          .fontColor(this.palette.inkSecond)

        if (this.calligraphyMode) {
          Text('向右滑看下一条')
            .fontSize(12)
            .fontColor(this.palette.inkThird)
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .flexShrink(1)
        }

        Blank()

        if (this.store.activeDeckEntry() !== undefined) {
          Row({ space: 5 }) {
            SymbolGlyph($r('sys.symbol.plus'))
              .fontSize(14)
              .fontColor([this.palette.onSeal])
            Text('发布')
              .fontSize(14)
              .fontWeight(FontWeight.Medium)
              .fontColor(this.palette.onSeal)
          }
          .height(44)
          .padding({ left: 18, right: 18 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.palette.seal)
          .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.96 })
          .onClick(() => {
            const active = this.store.activeDeckEntry();
            if (active !== undefined) {
              ArtVennHaptics.trigger('selection_tick');
              this.store.closeCardDeck();
              this.onPostToTimelineEntry(active.id, active.title);
            }
          })
        }
      }
      .width('100%')
      .padding({
        left: Math.max(ART_VENN_ADAPTIVE.sideMarginVp + 6, ART_VENN_WINDOW_INSETS.leftVp),
        right: Math.max(ART_VENN_ADAPTIVE.sideMarginVp + 6, ART_VENN_WINDOW_INSETS.rightVp),
        top: 10,
        bottom: ART_VENN_WINDOW_INSETS.floatingBottomBarActive
          ? (ART_VENN_WINDOW_INSETS.floatingTabClearanceVp + 10)
          : (ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 10)
      })
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.isDark ? '#F01B1A17' : '#F2F4F0E6')
    .onAreaChange((_oldArea: Area, newArea: Area) => {
      const w = Number(newArea.width);
      if (Number.isFinite(w) && w > 180 && Math.abs(w - this.measuredWidthVp) >= 1) {
        this.measuredWidthVp = w;
      }
    })
  }
}
