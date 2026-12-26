import {
  ArtVennArtworkPlate,
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HARMONY_TYPOGRAPHY,
  HDS_CARD_RADIUS_VP,
  HDS_INNER_RADIUS_VP,
  HarmonyPalette,
  resolveHarmonyPalette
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

/** Mounted fan card rotation angle per HarmonyOS H5 design matrix (9 degrees). */
export const TIMELINE_DECK_FAN_DEGREES: number = 9;

/**
 * Pure HarmonyOS 6 HDS veiled 9-degree mounted fan card deck:
 * - Preserves dimmed & blurred Timeline context behind the veil.
 * - Rounded 20 vp mounted scroll cards with `SymbolGlyph` controls and spring scrolling.
 * - Renders `ArtVennArtworkPlate` when a QA/offline media entry has no remote URL.
 */
@ComponentV2
export struct TimelineCardDeck {
  @Param @Require store: TimelineStore;
  @Param isDark: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param resolveMediaUrl: (rawSrc: string) => string = (s: string) => s;
  @Param onOpenCatalog: (catalogId: string, titleHint: string) => void = () => {};
  @Param onOpenWork: (workId: string, titleHint: string) => void = () => {};
  @Param onPostToTimelineEntry: (entryId: string, entryTitle: string) => void = () => {};

  @Local private dragOffsetX: number = 0;

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  private prevEntry(): TimelineEntry | undefined {
    return this.store.deckIndex > 0 ? this.store.deckEntries[this.store.deckIndex - 1] : undefined;
  }

  private nextEntry(): TimelineEntry | undefined {
    return this.store.deckIndex + 1 < this.store.deckEntries.length
      ? this.store.deckEntries[this.store.deckIndex + 1]
      : undefined;
  }

  private goPrev(): void {
    if (this.store.deckIndex > 0) {
      ArtVennHaptics.trigger('selection_tick');
      this.store.selectDeckIndex(this.store.deckIndex - 1);
    }
  }

  private goNext(): void {
    if (this.store.deckIndex + 1 < this.store.deckEntries.length) {
      ArtVennHaptics.trigger('selection_tick');
      this.store.selectDeckIndex(this.store.deckIndex + 1);
    }
  }

  private cardMediaRatio(entry: TimelineEntry): number {
    if (entry.media === null) {
      return 268 / 179;
    }
    return entry.media.height > entry.media.width ? (268 / 357) : (268 / 179);
  }

  @Builder
  BackFanCard(entry: TimelineEntry, angle: number, shiftX: number) {
    Column({ space: 8 }) {
      Text(entry.title)
        .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
        .fontSize(17)
        .fontColor(this.palette.inkSecond)
        .maxLines(1)
        .textOverflow({ overflow: TextOverflow.Ellipsis })
      if (timelineEntryDateText(entry) !== null) {
        Text(timelineEntryDateText(entry)!)
          .fontSize(12)
          .fontColor(this.palette.inkThird)
      }
    }
    .width('84%')
    .height('68%')
    .padding(18)
    .borderRadius(HDS_CARD_RADIUS_VP)
    .alignItems(HorizontalAlign.Start)
    .backgroundColor(this.palette.grouped)
    .border({ width: 0.7, color: this.palette.borderRule })
    .opacity(0.62)
    .scale({ x: 0.92, y: 0.92 })
    .translate({ x: shiftX, y: 12 })
    .rotate({ z: 1, angle: angle })
    .animation({ duration: 260, curve: Curve.FastOutSlowIn })
  }

  @Builder
  ActiveMountedCard(entry: TimelineEntry) {
    Scroll() {
      Column({ space: 14 }) {
        // Dynasty & dispute / multi tag line
        Row({ space: 8 }) {
          Text(timelineEraInfo(timelineEraOf(entry.chapter, entry.polity)).name)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(13)
            .fontColor(this.palette.seal)
            .padding({ left: 8, right: 8, top: 3, bottom: 3 })
            .borderRadius(HARMONY_RADII.sealStampVp)
            .border({ width: 0.7, color: this.palette.seal })

          if (entry.disputed) {
            Text('异说')
              .fontSize(11)
              .fontColor(this.palette.seal)
              .padding({ left: 6, right: 6, top: 2, bottom: 2 })
              .borderRadius(HARMONY_RADII.sealStampVp)
              .backgroundColor(this.palette.sealWash)
          } else if (entry.precision === 'multi') {
            Text('多期')
              .fontSize(11)
              .fontColor(this.palette.inkSecond)
              .padding({ left: 6, right: 6, top: 2, bottom: 2 })
              .borderRadius(HARMONY_RADII.sealStampVp)
              .backgroundColor(this.palette.slot)
          }

          Blank()
          if (entry.polity !== null) {
            Text(entry.polity).fontSize(12).fontColor(this.palette.inkThird)
          }
        }
        .width('100%')

        // Approved uncropped artwork frame on mat ground
        if (entry.media !== null) {
          if (this.resolveMediaUrl(entry.media.src).length > 0) {
            Image(this.resolveMediaUrl(entry.media.src))
              .width('100%')
              .aspectRatio(this.cardMediaRatio(entry))
              .objectFit(ImageFit.Contain)
              .borderRadius(HDS_INNER_RADIUS_VP)
              .backgroundColor(this.palette.mat)
              .onClick(() => {
                if (entry.catalogId !== null) {
                  this.store.closeCardDeck();
                  this.onOpenCatalog(entry.catalogId, entry.fullTitle);
                }
              })
          } else {
            Column() {
              ArtVennArtworkPlate({
                itemId: entry.catalogId ?? entry.id,
                mediaId: entry.id,
                title: entry.fullTitle,
                subtitle: timelineEraInfo(timelineEraOf(entry.chapter, entry.polity)).name,
                isDark: this.isDark,
                allowQaShowcase: this.qaShowcaseEnabled
              })
            }
            .width('100%')
            .aspectRatio(this.cardMediaRatio(entry))
            .borderRadius(HDS_INNER_RADIUS_VP)
            .clip(true)
            .onClick(() => {
              if (entry.catalogId !== null) {
                this.store.closeCardDeck();
                this.onOpenCatalog(entry.catalogId, entry.fullTitle);
              }
            })
          }
        }

        // Full title & archive metadata
        Column({ space: 6 }) {
          Text(entry.fullTitle)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(HARMONY_TYPOGRAPHY.workTitleFp)
            .fontColor(this.palette.ink)
            .width('100%')

          if (timelineEntryDateText(entry) !== null) {
            Text(`年代：${timelineEntryDateText(entry)!}`)
              .fontSize(13)
              .fontColor(this.palette.inkSecond)
              .width('100%')
          }
          if (entry.province !== null) {
            Text(`地域：${entry.province}`)
              .fontSize(13)
              .fontColor(this.palette.inkSecond)
              .width('100%')
          }
          if (entry.holder !== null) {
            Text(`收藏 / 现存：${entry.holder}`)
              .fontSize(13)
              .fontColor(this.palette.inkSecond)
              .width('100%')
          }
        }
        .width('100%')
        .alignItems(HorizontalAlign.Start)

        // Primary actions: Catalog archive & Post to timeline entry
        Row({ space: 10 }) {
          if (entry.catalogId !== null) {
            Button('查看馆藏档案')
              .type(ButtonType.Capsule)
              .backgroundColor(this.palette.seal)
              .fontColor(this.palette.onSeal)
              .fontSize(13)
              .height(40)
              .layoutWeight(1)
              .onClick(() => {
                ArtVennHaptics.trigger('selection_tick');
                const catId = entry.catalogId;
                if (catId !== null) {
                  this.store.closeCardDeck();
                  this.onOpenCatalog(catId, entry.fullTitle);
                }
              })
          }

          Button('发布到此节点')
            .type(ButtonType.Capsule)
            .backgroundColor(entry.catalogId !== null ? this.palette.sealWash : this.palette.seal)
            .fontColor(entry.catalogId !== null ? this.palette.seal : this.palette.onSeal)
            .fontSize(13)
            .height(40)
            .layoutWeight(1)
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.store.closeCardDeck();
              this.onPostToTimelineEntry(entry.id, entry.title);
            })
        }
        .width('100%')

        // Entry posts list (`readTimelineEntryPosts`)
        Column({ space: 10 }) {
          Divider().color(this.palette.borderRule)
          Row() {
            Text(
              timelinePostCountText(Math.max(this.store.deckPostsTotal, this.store.postCountFor(entry.id))) ?? '节点帖子'
            )
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(16)
              .fontColor(this.palette.ink)
              .layoutWeight(1)
            if (this.store.deckPostsLoading) {
              LoadingProgress().width(16).height(16).color(this.palette.seal)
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
                .fontWeight(FontWeight.Medium)
                .fontColor(this.palette.seal)
                .onClick(() => {
                  this.store.loadDeckEntryPosts(entry.id, true);
                })
            }
            .width('100%')
          } else if (!this.store.deckPostsLoading && this.store.deckPosts.length === 0) {
            Text('此节点暂未关联公开作品，可点击上方「发布到此节点」分享临习或考记。')
              .fontSize(13)
              .lineHeight(20)
              .fontColor(this.palette.inkThird)
              .width('100%')
          } else {
            ForEach(this.store.deckPosts.slice(), (work: PublishedWorkItem) => {
              Row({ space: 10 }) {
                if (work.coverSrc !== undefined && this.resolveMediaUrl(work.coverSrc).length > 0) {
                  Image(this.resolveMediaUrl(work.coverSrc))
                    .width(56)
                    .height(56)
                    .borderRadius(10)
                    .objectFit(ImageFit.Cover)
                    .backgroundColor(this.palette.mat)
                } else if (this.qaShowcaseEnabled && work.id.startsWith('qa-synthetic-')) {
                  Column() {
                    ArtVennArtworkPlate({
                      itemId: work.id,
                      mediaId: work.coverMediaId ?? '',
                      title: work.title,
                      subtitle: '',
                      isDark: this.isDark,
                      allowQaShowcase: this.qaShowcaseEnabled
                    })
                  }
                  .width(56)
                  .height(56)
                  .borderRadius(10)
                  .clip(true)
                }
                Column({ space: 4 }) {
                  Text(work.title.length > 0 ? work.title : '无题作品')
                    .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                    .fontSize(15)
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
                  .fontSize(14)
                  .fontColor([this.palette.inkThird])
              }
              .width('100%')
              .padding({ left: 10, right: 10, top: 8, bottom: 8 })
              .borderRadius(12)
              .backgroundColor(this.palette.grouped)
              .onClick(() => {
                ArtVennHaptics.trigger('selection_tick');
                this.store.closeCardDeck();
                this.onOpenWork(work.id, work.title);
              })
            }, (work: PublishedWorkItem) => `deck_post_${work.id}`)

            if (this.store.hasMoreDeckPosts()) {
              Button(this.store.deckPostsLoading ? '载入中…' : '继续加载')
                .type(ButtonType.Capsule)
                .backgroundColor(this.palette.slot)
                .fontColor(this.palette.ink)
                .fontSize(13)
                .height(38)
                .width('100%')
                .enabled(!this.store.deckPostsLoading)
                .onClick(() => {
                  this.store.loadDeckEntryPosts(entry.id, false);
                })
            }
          }
        }
        .width('100%')
      }
      .padding({ left: 18, right: 18, top: 18, bottom: 26 })
    }
    .edgeEffect(EdgeEffect.Spring)
    .scrollBar(BarState.Off)
    .width('90%')
    .height('78%')
    .borderRadius(HDS_CARD_RADIUS_VP)
    .clip(true)
    .backgroundColor(this.palette.paper)
    .border({ width: 0.8, color: this.palette.borderRule })
    .shadow(ShadowStyle.OUTER_DEFAULT_MD)
    .translate({ x: this.dragOffsetX, y: 0 })
    .rotate({ z: 1, angle: Math.max(-TIMELINE_DECK_FAN_DEGREES, Math.min(TIMELINE_DECK_FAN_DEGREES, this.dragOffsetX * 0.04)) })
    .animation({ duration: 240, curve: Curve.FastOutSlowIn })
    .gesture(
      PanGesture({ direction: PanDirection.Horizontal, distance: 16 })
        .onActionUpdate((event: GestureEvent) => {
          this.dragOffsetX = Math.max(-140, Math.min(140, event.offsetX));
        })
        .onActionEnd((event: GestureEvent) => {
          const offset = event.offsetX;
          this.dragOffsetX = 0;
          if (offset < -54) {
            this.goNext();
          } else if (offset > 54) {
            this.goPrev();
          }
        })
    )
  }

  build() {
    Column() {
      // Top bar: circular close SymbolGlyph + centered deck counter
      Row() {
        Row() {
          SymbolGlyph($r('sys.symbol.xmark'))
            .fontSize(18)
            .fontColor(['#F4F0E6'])
        }
        .width(42)
        .height(42)
        .justifyContent(FlexAlign.Center)
        .borderRadius(HARMONY_RADII.capsuleVp)
        .backgroundColor('#551B1A17')
        .accessibilityText('关闭卡片叠')
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.store.closeCardDeck();
        })

        Text(`${this.store.deckIndex + 1} / ${this.store.deckEntries.length}`)
          .fontSize(14)
          .fontWeight(FontWeight.Medium)
          .fontColor('#F4F0E6')
          .layoutWeight(1)
          .textAlign(TextAlign.Center)

        Row().width(42).height(42)
      }
      .width('100%')
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 48, bottom: 8 })

      // 9-degree mounted fan deck stage
      Stack({ alignContent: Alignment.Center }) {
        if (this.prevEntry() !== undefined) {
          this.BackFanCard(this.prevEntry()!, -TIMELINE_DECK_FAN_DEGREES, -26)
        }
        if (this.nextEntry() !== undefined) {
          this.BackFanCard(this.nextEntry()!, TIMELINE_DECK_FAN_DEGREES, 26)
        }
        if (this.store.activeDeckEntry() !== undefined) {
          this.ActiveMountedCard(this.store.activeDeckEntry()!)
        }
      }
      .width('100%')
      .layoutWeight(1)

      // Bottom card navigation controls with native SymbolGlyph chevrons
      Row({ space: 18 }) {
        Row({ space: 6 }) {
          SymbolGlyph($r('sys.symbol.chevron_left'))
            .fontSize(14)
            .fontColor([this.store.deckIndex > 0 ? '#F4F0E6' : '#66F4F0E6'])
          Text('上一条')
            .fontSize(14)
            .fontColor(this.store.deckIndex > 0 ? '#F4F0E6' : '#66F4F0E6')
        }
        .padding({ left: 16, right: 16, top: 10, bottom: 10 })
        .borderRadius(HARMONY_RADII.capsuleVp)
        .backgroundColor('#551B1A17')
        .onClick(() => {
          this.goPrev();
        })

        Row({ space: 6 }) {
          Text('下一条')
            .fontSize(14)
            .fontColor(this.store.deckIndex + 1 < this.store.deckEntries.length ? '#F4F0E6' : '#66F4F0E6')
          SymbolGlyph($r('sys.symbol.chevron_right'))
            .fontSize(14)
            .fontColor([this.store.deckIndex + 1 < this.store.deckEntries.length ? '#F4F0E6' : '#66F4F0E6'])
        }
        .padding({ left: 16, right: 16, top: 10, bottom: 10 })
        .borderRadius(HARMONY_RADII.capsuleVp)
        .backgroundColor('#551B1A17')
        .onClick(() => {
          this.goNext();
        })
      }
      .padding({ top: 10, bottom: 32 })
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#C41B1A17')
    .backdropBlur(18)
  }
}
