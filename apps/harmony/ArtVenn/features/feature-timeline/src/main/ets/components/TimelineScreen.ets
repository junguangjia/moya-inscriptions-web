import { SymbolGlyphModifier } from '@kit.ArkUI';
import {
  HdsNavigation,
  HdsNavigationTitleMode
} from '@kit.UIDesignKit';
import {
  ArtVennArtworkPlate,
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HARMONY_TYPOGRAPHY,
  HDS_CARD_RADIUS_VP,
  HDS_FLOATING_TAB_CLEARANCE_VP,
  HDS_HEADER_CLEARANCE_VP,
  HDS_INNER_RADIUS_VP,
  HarmonyPalette,
  HdsEmptyStateView,
  buildHdsTitleBarStyle,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import { TimelineEntry } from '@artvenn/core-model';
import {
  TIMELINE_UNDATED_TEXT,
  TimelineRailCell,
  TimelineRow,
  formatTimelineGap,
  formatTimelineYearRange,
  timelineEntryMetaLine,
  timelineEraInfo
} from '../model/TimelineDynastyModel';
import { TimelineStore } from '../state/TimelineStore';
import { YearSheet } from './YearSheet';
import { TimelineCardDeck } from './TimelineCardDeck';

/**
 * Pure HarmonyOS 6 HDS 22-dynasty chronological Timeline (`HdsNavigation` FREE +
 * `IMMERSIVE_GRADIENT_BLUR`, throttled <= 2 Hz year trigger opening `YearSheet`,
 * pinned fading dynasty header, 20 vp rounded chronological cards, 22-glyph rail,
 * and full-window 9-degree mounted fan card deck).
 */
@ComponentV2
export struct TimelineScreen {
  @Param @Require store: TimelineStore;
  @Param isDark: boolean = false;
  @Param highContrast: boolean = false;
  @Param reduceMotion: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param resolveMediaUrl: (rawSrc: string) => string = (s: string) => s;
  @Param onOpenCatalog: (catalogId: string, titleHint: string) => void = () => {};
  @Param onOpenWork: (workId: string, titleHint: string) => void = () => {};
  @Param onPostToTimelineEntry: (entryId: string, entryTitle: string) => void = () => {};
  @Param onEnableQaShowcase: (() => void) | undefined = undefined;

  private readonly tabNavStack: NavPathStack = new NavPathStack();
  private readonly listScroller: Scroller = new Scroller();

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Monitor('store.jumpRevision')
  onJumpRevisionChanged(): void {
    if (this.store.pendingJumpRowIndex >= 0 && this.store.pendingJumpRowIndex < this.store.rows.length) {
      this.listScroller.scrollToIndex(this.store.pendingJumpRowIndex, true);
    }
  }

  private isRailCellActive(cell: TimelineRailCell): boolean {
    for (let i = 0; i < cell.eras.length; i++) {
      if (cell.eras[i] === this.store.pinnedEra) {
        return true;
      }
    }
    return false;
  }

  @Builder
  YearSheetBuilder() {
    YearSheet({
      store: this.store,
      isDark: this.isDark,
      onJumped: (rowIdx: number) => {
        if (rowIdx >= 0) {
          this.listScroller.scrollToIndex(rowIdx, true);
        }
      }
    })
  }

  @Builder
  AxisMarkDot(row: TimelineRow) {
    Column() {
      if (row.mark === 'ring') {
        Column()
          .width(10)
          .height(10)
          .borderRadius(5)
          .backgroundColor(this.palette.paper)
          .border({ width: 1.8, color: this.palette.seal })
      } else if (row.mark === 'dot') {
        Column()
          .width(8)
          .height(8)
          .borderRadius(4)
          .backgroundColor(this.palette.ink)
      } else if (row.mark === 'bar') {
        Column()
          .width(3)
          .height(14)
          .borderRadius(2)
          .backgroundColor(this.palette.inkSecond)
      } else if (row.mark === 'multi') {
        Column({ space: 2 }) {
          Column().width(5).height(5).borderRadius(3).backgroundColor(this.palette.inkSecond)
          Column().width(5).height(5).borderRadius(3).backgroundColor(this.palette.inkThird)
        }
      }
    }
    .width(18)
    .alignItems(HorizontalAlign.Center)
    .padding({ top: 14 })
  }

  @Builder
  EntryRowView(row: TimelineRow) {
    if (row.entry !== undefined) {
      Row({ space: 6 }) {
        // Year gutter
        Column() {
          if (row.yearLines !== null) {
            ForEach(row.yearLines.slice(), (line: string, idx: number) => {
              Text(line)
                .fontSize(idx === 0 ? 12 : 11)
                .fontWeight(idx === 0 ? FontWeight.Medium : FontWeight.Normal)
                .fontColor(idx === 0 ? this.palette.inkSecond : this.palette.inkThird)
                .textAlign(TextAlign.End)
                .width('100%')
            }, (line: string, idx: number) => `${row.key}_yl_${idx}_${line}`)
          }
        }
        .width(46)
        .alignItems(HorizontalAlign.End)
        .padding({ top: 12 })

        this.AxisMarkDot(row)

        // Elevated HarmonyOS 6 chronological card
        Column({ space: 8 }) {
          Row({ space: 6 }) {
            Text(row.entry.title)
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(16)
              .fontColor(this.palette.ink)
              .maxLines(2)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
              .layoutWeight(1)

            if (row.entry.disputed) {
              Text('异说')
                .fontSize(10)
                .fontColor(this.palette.seal)
                .padding({ left: 6, right: 6, top: 2, bottom: 2 })
                .borderRadius(HARMONY_RADII.sealStampVp)
                .backgroundColor(this.palette.sealWash)
                .border({ width: 0.6, color: this.palette.seal })
            } else if (row.entry.precision === 'multi') {
              Text('多期')
                .fontSize(10)
                .fontColor(this.palette.inkThird)
                .padding({ left: 6, right: 6, top: 2, bottom: 2 })
                .borderRadius(HARMONY_RADII.sealStampVp)
                .backgroundColor(this.palette.slot)
            }
          }
          .width('100%')

          if (timelineEntryMetaLine(row.entry, this.store.postCountFor(row.entry.id)).length > 0) {
            Text(timelineEntryMetaLine(row.entry, this.store.postCountFor(row.entry.id)))
              .fontSize(12)
              .fontColor(this.palette.inkThird)
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
              .width('100%')
          }

          if (row.entry.media !== null) {
            if (this.resolveMediaUrl(row.entry.media.src).length > 0) {
              Image(this.resolveMediaUrl(row.entry.media.src))
                .width('100%')
                .aspectRatio(row.entry.media.height > row.entry.media.width ? (268 / 357) : (268 / 179))
                .objectFit(ImageFit.Cover)
                .borderRadius(HDS_INNER_RADIUS_VP)
                .backgroundColor(this.palette.mat)
            } else {
              Column() {
                ArtVennArtworkPlate({
                  itemId: row.entry.catalogId ?? row.entry.id,
                  mediaId: row.entry.id,
                  title: row.entry.title,
                  subtitle: timelineEraInfo(row.era).name,
                  isDark: this.isDark,
                  allowQaShowcase: this.qaShowcaseEnabled
                })
              }
              .width('100%')
              .aspectRatio(row.entry.media.height > row.entry.media.width ? (268 / 357) : (268 / 179))
              .borderRadius(HDS_INNER_RADIUS_VP)
              .clip(true)
            }
          }
        }
        .layoutWeight(1)
        .padding(14)
        .borderRadius(18)
        .backgroundColor(this.palette.raised)
        .border({ width: 0.5, color: this.palette.borderRule })
        .shadow(this.isDark ? undefined : ShadowStyle.OUTER_DEFAULT_XS)
        .alignItems(HorizontalAlign.Start)
        .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.98 })
      }
      .width('100%')
      .alignItems(VerticalAlign.Top)
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: 38, top: 5, bottom: 5 })
      .onClick(() => {
        if (row.entry !== undefined) {
          ArtVennHaptics.trigger('selection_tick');
          this.store.openCardDeckForEntry(row.entry.id);
        }
      })
    }
  }

  @Builder
  GroupRowView(row: TimelineRow) {
    Row({ space: 6 }) {
      Column() {
        if (row.yearLines !== null) {
          ForEach(row.yearLines.slice(), (line: string, idx: number) => {
            Text(line)
              .fontSize(idx === 0 ? 12 : 11)
              .fontColor(idx === 0 ? this.palette.inkSecond : this.palette.inkThird)
              .textAlign(TextAlign.End)
              .width('100%')
          }, (line: string, idx: number) => `${row.key}_gyl_${idx}_${line}`)
        }
      }
      .width(46)
      .alignItems(HorizontalAlign.End)
      .padding({ top: 12 })

      this.AxisMarkDot(row)

      Column({ space: 8 }) {
        Row({ space: 8 }) {
          Text(row.groupTitle ?? '')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(15)
            .fontColor(this.palette.ink)
            .layoutWeight(1)
          Row({ space: 4 }) {
            Text(`${row.groupEntries?.length ?? 0} 件`)
              .fontSize(11)
              .fontWeight(FontWeight.Medium)
              .fontColor(this.palette.seal)
            SymbolGlyph(row.groupExpanded ? $r('sys.symbol.chevron_up') : $r('sys.symbol.chevron_down'))
              .fontSize(12)
              .fontColor([this.palette.seal])
          }
          .padding({ left: 8, right: 8, top: 3, bottom: 3 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.palette.sealWash)
        }
        .width('100%')

        if (!row.groupExpanded && row.groupSummary !== undefined) {
          Text(row.groupSummary)
            .fontSize(12)
            .fontColor(this.palette.inkThird)
            .maxLines(2)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .width('100%')
        } else if (row.groupExpanded && row.groupEntries !== undefined) {
          Column({ space: 6 }) {
            ForEach(row.groupEntries.slice(), (item: TimelineEntry) => {
              Row() {
                Column({ space: 2 }) {
                  Text(item.title)
                    .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                    .fontSize(14)
                    .fontColor(this.palette.ink)
                  if (timelineEntryMetaLine(item, this.store.postCountFor(item.id)).length > 0) {
                    Text(timelineEntryMetaLine(item, this.store.postCountFor(item.id)))
                      .fontSize(11)
                      .fontColor(this.palette.inkThird)
                  }
                }
                .alignItems(HorizontalAlign.Start)
                .layoutWeight(1)

                SymbolGlyph($r('sys.symbol.chevron_right'))
                  .fontSize(13)
                  .fontColor([this.palette.inkThird])
              }
              .width('100%')
              .padding({ left: 10, right: 10, top: 8, bottom: 8 })
              .borderRadius(12)
              .backgroundColor(this.palette.grouped)
              .onClick(() => {
                ArtVennHaptics.trigger('selection_tick');
                this.store.openCardDeckForEntry(item.id);
              })
            }, (item: TimelineEntry) => `grp_item_${item.id}`)
          }
          .width('100%')
        }
      }
      .layoutWeight(1)
      .padding(14)
      .borderRadius(HDS_CARD_RADIUS_VP)
      .backgroundColor(this.palette.raised)
      .border({ width: 0.6, color: this.palette.borderRule })
      .onClick(() => {
        if (row.groupKey !== undefined) {
          ArtVennHaptics.trigger('selection_tick');
          this.store.toggleGroupExpanded(row.groupKey);
        }
      })
    }
    .width('100%')
    .alignItems(VerticalAlign.Top)
    .padding({ left: HARMONY_SPACING.sideMarginVp, right: 38, top: 6, bottom: 8 })
  }

  @Builder
  TimelineRowBuilder(row: TimelineRow) {
    if (row.kind === 'head') {
      Column({ space: 4 }) {
        Row({ space: 10 }) {
          Text(timelineEraInfo(row.era).name)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(HARMONY_TYPOGRAPHY.sectionTitleFp)
            .fontColor(this.palette.ink)
          Text(formatTimelineYearRange(timelineEraInfo(row.era).startYear, timelineEraInfo(row.era).endYear))
            .fontSize(12)
            .fontColor(this.palette.inkThird)
        }
        if (timelineEraInfo(row.era).note !== null) {
          Text(timelineEraInfo(row.era).note!)
            .fontSize(12)
            .fontColor(this.palette.inkThird)
        }
      }
      .width('100%')
      .alignItems(HorizontalAlign.Start)
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: 42, top: 22, bottom: 8 })
    } else if (row.kind === 'empty') {
      Row({ space: 8 }) {
        Text(timelineEraInfo(row.era).name)
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(18)
          .fontColor(this.palette.inkSecond)
        Text(formatTimelineYearRange(timelineEraInfo(row.era).startYear, timelineEraInfo(row.era).endYear))
          .fontSize(12)
          .fontColor(this.palette.inkThird)
      }
      .width('100%')
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: 42, top: 14, bottom: 10 })
    } else if (row.kind === 'gap') {
      Row({ space: 8 }) {
        Row().width(46)
        Text(formatTimelineGap(row.gapYears))
          .fontSize(11)
          .fontColor(this.palette.inkThird)
          .padding({ left: 10, right: 10, top: 3, bottom: 3 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.palette.slot)
      }
      .width('100%')
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: 42, top: 6, bottom: 6 })
    } else if (row.kind === 'undated') {
      Row({ space: 8 }) {
        Row().width(46)
        Text(TIMELINE_UNDATED_TEXT)
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(13)
          .fontColor(this.palette.inkThird)
      }
      .width('100%')
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: 42, top: 14, bottom: 4 })
    } else if (row.kind === 'marker') {
      Row({ space: 10 }) {
        Text(row.yearLines !== null && row.yearLines.length > 0 ? row.yearLines[0] : '今')
          .fontSize(12)
          .fontColor(this.palette.seal)
          .width(46)
          .textAlign(TextAlign.End)
        Column().width(8).height(8).borderRadius(4).backgroundColor(this.palette.seal)
        Text('今 · 续书未已')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(14)
          .fontColor(this.palette.inkSecond)
      }
      .width('100%')
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: 42, top: 16, bottom: 20 })
    } else if (row.kind === 'group') {
      this.GroupRowView(row)
    } else {
      this.EntryRowView(row)
    }
  }

  build() {
    Stack({ alignContent: Alignment.TopStart }) {
      HdsNavigation(this.tabNavStack) {
        Column() {
          // Compact throttled year capsule + dynasty cue directly under HdsNavigation title
          Row({ space: 8 }) {
            Row({ space: 6 }) {
              SymbolGlyph($r('sys.symbol.calendar'))
                .fontSize(14)
                .fontColor([this.palette.seal])
              Text(this.store.barYearLabel)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(14)
                .fontWeight(FontWeight.Medium)
                .fontColor(this.palette.ink)
              SymbolGlyph($r('sys.symbol.chevron_down'))
                .fontSize(12)
                .fontColor([this.palette.seal])
            }
            .height(34)
            .padding({ left: 12, right: 12 })
            .borderRadius(HARMONY_RADII.capsuleVp)
            .backgroundColor(this.palette.raised)
            .border({ width: 0.6, color: this.palette.borderRule })
            .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.96 })
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.store.openYearSheet();
            })

            if (this.store.rows.length > 0) {
              Text(this.store.pinnedEraInfo().name)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(14)
                .fontColor(this.palette.seal)
                .padding({ left: 10, right: 10, top: 5, bottom: 5 })
                .borderRadius(HARMONY_RADII.capsuleVp)
                .backgroundColor(this.palette.sealWash)
            }

            Blank()

            if (this.store.loadingRemainder) {
              Row({ space: 6 }) {
                LoadingProgress().width(14).height(14).color(this.palette.seal)
                Text('续载全卷').fontSize(11).fontColor(this.palette.inkThird)
              }
            }
          }
          .width('100%')
          .padding({
            left: HARMONY_SPACING.sideMarginVp,
            right: HARMONY_SPACING.sideMarginVp,
            top: HDS_HEADER_CLEARANCE_VP,
            bottom: 8
          })

          // Inline partial-fallback retry banner
          if (this.store.rows.length > 0 && this.store.errorMessage.length > 0) {
            Row({ space: 8 }) {
              Text(this.store.errorMessage)
                .fontSize(12)
                .fontColor(this.palette.inkSecond)
                .maxLines(1)
                .textOverflow({ overflow: TextOverflow.Ellipsis })
                .layoutWeight(1)
              Text('重试')
                .fontSize(12)
                .fontWeight(FontWeight.Medium)
                .fontColor(this.palette.seal)
                .onClick(() => {
                  this.store.loadTimeline(true);
                })
            }
            .width('100%')
            .padding({ left: 14, right: 14, top: 8, bottom: 8 })
            .margin({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, bottom: 6 })
            .borderRadius(HDS_INNER_RADIUS_VP)
            .backgroundColor(this.palette.raised)
            .border({ width: 0.5, color: this.palette.borderRule })
          }

          // Main chronological area
          Stack({ alignContent: Alignment.TopEnd }) {
            if (this.store.loading && this.store.rows.length === 0) {
              Column({ space: 10 }) {
                LoadingProgress().width(28).height(28).color(this.palette.seal)
                Text('正在展卷编年…')
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(15)
                  .fontColor(this.palette.inkThird)
              }
              .width('100%')
              .height('100%')
              .justifyContent(FlexAlign.Center)
            } else if (this.store.errorMessage.length > 0 && this.store.rows.length === 0) {
              Column() {
                HdsEmptyStateView({
                  symbol: $r('sys.symbol.clock'),
                  headline: '时间轴暂不可用',
                  body: this.store.errorMessage,
                  primaryActionLabel: '重试',
                  secondaryActionLabel: this.onEnableQaShowcase !== undefined ? '载入全量模拟内容' : '',
                  isDark: this.isDark,
                  onPrimaryAction: () => {
                    this.store.loadTimeline(true);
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
              .height('100%')
              .justifyContent(FlexAlign.Center)
            } else {
              List({ scroller: this.listScroller }) {
                ForEach(this.store.rows.slice(), (row: TimelineRow) => {
                  ListItem() {
                    this.TimelineRowBuilder(row)
                  }
                }, (row: TimelineRow) => `${row.key}_${row.groupExpanded ? '1' : '0'}`)
              }
              .width('100%')
              .height('100%')
              .padding({ top: 4, bottom: HDS_FLOATING_TAB_CLEARANCE_VP })
              .edgeEffect(EdgeEffect.Spring)
              .scrollBar(BarState.Off)
              .onScrollIndex((firstIndex: number) => {
                this.store.updateVisibleRow(firstIndex);
              })
              .onScrollStop(() => {
                this.store.updateVisibleRow(this.store.activeRowIndex, Date.now(), true);
              })

              // Right-edge 22-glyph dynasty section index rail
              if (this.store.railCells.length > 0) {
                Column({ space: 1 }) {
                  ForEach(this.store.railCells.slice(), (cell: TimelineRailCell) => {
                    Text(cell.glyph)
                      .fontSize(10)
                      .fontWeight(this.isRailCellActive(cell) ? FontWeight.Bold : FontWeight.Normal)
                      .fontColor(
                        this.isRailCellActive(cell)
                          ? this.palette.seal
                          : (cell.count > 0 || cell.waits ? this.palette.inkSecond : this.palette.inkThird)
                      )
                      .width(24)
                      .height(18)
                      .textAlign(TextAlign.Center)
                      .borderRadius(9)
                      .backgroundColor(this.isRailCellActive(cell) ? this.palette.sealWash : Color.Transparent)
                      .onClick(() => {
                        ArtVennHaptics.trigger('selection_tick');
                        if (cell.eras.length > 0) {
                          this.store.jumpToEra(cell.eras[0]);
                        } else {
                          this.store.jumpToRowIndex(cell.firstRow);
                        }
                      })
                  }, (cell: TimelineRailCell) => `rail_g_${cell.glyph}`)
                }
                .padding({ top: 4, bottom: HDS_FLOATING_TAB_CLEARANCE_VP, right: 4 })
                .height('100%')
                .justifyContent(FlexAlign.SpaceBetween)
              }
            }
          }
          .width('100%')
          .layoutWeight(1)
        }
        .width('100%')
        .height('100%')
      }
      .mode(NavigationMode.Stack)
      .titleMode(HdsNavigationTitleMode.FREE)
      .bindToScrollable([this.listScroller])
      .titleBar({
        style: buildHdsTitleBarStyle(this.palette, this.isDark, this.highContrast),
        content: {
          title: {
            mainTitle: '时间轴',
            subTitle: this.store.rows.length > 0
              ? `${this.store.pinnedEraInfo().name} · ${formatTimelineYearRange(
                this.store.pinnedEraInfo().startYear,
                this.store.pinnedEraInfo().endYear
              )}`
              : undefined
          },
          menu: {
            value: [
              {
                content: {
                  label: '纪年与朝代',
                  icon: new SymbolGlyphModifier($r('sys.symbol.calendar')).fontColor([this.palette.seal]),
                  action: () => {
                    ArtVennHaptics.trigger('selection_tick');
                    this.store.openYearSheet();
                  }
                }
              }
            ]
          }
        }
      })
      .width('100%')
      .height('100%')
      .bindSheet($$this.store.yearSheetOpen, this.YearSheetBuilder(), {
        detents: [SheetSize.MEDIUM, SheetSize.LARGE],
        title: { title: '纪年与朝代' },
        backgroundColor: this.palette.paper,
        dragBar: true,
        onDisappear: () => {
          this.store.closeYearSheet();
        }
      })

      // Full-window veiled 9-degree mounted fan card deck overlay
      if (this.store.deckOpen) {
        TimelineCardDeck({
          store: this.store,
          isDark: this.isDark,
          qaShowcaseEnabled: this.qaShowcaseEnabled,
          resolveMediaUrl: this.resolveMediaUrl,
          onOpenCatalog: this.onOpenCatalog,
          onOpenWork: this.onOpenWork,
          onPostToTimelineEntry: this.onPostToTimelineEntry
        })
      }
    }
    .width('100%')
    .height('100%')
  }
}
