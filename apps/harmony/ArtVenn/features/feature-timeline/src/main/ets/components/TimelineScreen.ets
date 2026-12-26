import {
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HARMONY_TYPOGRAPHY,
  HarmonyPalette,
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
 * Native 22-dynasty chronological Timeline screen (`behavior-timeline-home-feed`,
 * `behavior-harmony-22-dynasty-timeline-and-year-sheet`):
 * - Left-end throttled (<= 2 Hz) year trigger opening redesigned `YearSheet`.
 * - Pinned fading dynasty header on Xuan paper.
 * - Vertical chronological axis with `隔 N 年` gaps, foldable 3+ groups, `年代不详`,
 *   and right-edge 22-glyph dynasty section index rail.
 * - Full-window veiled 9-degree mounted fan card deck overlay.
 */
@ComponentV2
export struct TimelineScreen {
  @Param @Require store: TimelineStore;
  @Param isDark: boolean = false;
  @Param resolveMediaUrl: (rawSrc: string) => string = (s: string) => s;
  @Param onOpenCatalog: (catalogId: string, titleHint: string) => void = () => {};
  @Param onOpenWork: (workId: string, titleHint: string) => void = () => {};
  @Param onPostToTimelineEntry: (entryId: string, entryTitle: string) => void = () => {};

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
          .width(9)
          .height(9)
          .borderRadius(5)
          .backgroundColor(this.palette.paper)
          .border({ width: 1.6, color: this.palette.seal })
      } else if (row.mark === 'dot') {
        Column()
          .width(7)
          .height(7)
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
    .padding({ top: 6 })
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
                .fontColor(idx === 0 ? this.palette.inkSecond : this.palette.inkThird)
                .textAlign(TextAlign.End)
                .width('100%')
            }, (line: string, idx: number) => `${row.key}_yl_${idx}_${line}`)
          }
        }
        .width(48)
        .alignItems(HorizontalAlign.End)
        .padding({ top: 3 })

        this.AxisMarkDot(row)

        // Content column
        Column({ space: 5 }) {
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
                .padding({ left: 5, right: 5, top: 1, bottom: 1 })
                .borderRadius(HARMONY_RADII.sealStampVp)
                .border({ width: 0.6, color: this.palette.seal })
            } else if (row.entry.precision === 'multi') {
              Text('多期')
                .fontSize(10)
                .fontColor(this.palette.inkThird)
                .padding({ left: 5, right: 5, top: 1, bottom: 1 })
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

          if (row.entry.media !== null && this.resolveMediaUrl(row.entry.media.src).length > 0) {
            Image(this.resolveMediaUrl(row.entry.media.src))
              .width('100%')
              .aspectRatio(row.entry.media.height > row.entry.media.width ? (268 / 357) : (268 / 179))
              .objectFit(ImageFit.Cover)
              .backgroundColor(this.palette.mat)
              .margin({ top: 4 })
          }
        }
        .layoutWeight(1)
        .alignItems(HorizontalAlign.Start)
        .padding({ bottom: 12 })
      }
      .width('100%')
      .alignItems(VerticalAlign.Top)
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: 40, top: 6 })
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
      .width(48)
      .alignItems(HorizontalAlign.End)
      .padding({ top: 8 })

      this.AxisMarkDot(row)

      Column({ space: 6 }) {
        Row({ space: 8 }) {
          Text(row.groupTitle ?? '')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(15)
            .fontColor(this.palette.ink)
            .layoutWeight(1)
          Text(`${row.groupEntries?.length ?? 0} 件 ${row.groupExpanded ? '收起' : '展开'}`)
            .fontSize(11)
            .fontColor(this.palette.seal)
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
          Column({ space: 8 }) {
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

                Text('→').fontSize(12).fontColor(this.palette.inkThird)
              }
              .width('100%')
              .padding({ top: 6, bottom: 6 })
              .border({ width: { top: 0.5 }, color: this.palette.borderRule })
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
      .padding(12)
      .backgroundColor(this.palette.grouped)
      .border({ width: 0.7, color: this.palette.borderRule })
      .onClick(() => {
        if (row.groupKey !== undefined) {
          ArtVennHaptics.trigger('selection_tick');
          this.store.toggleGroupExpanded(row.groupKey);
        }
      })
    }
    .width('100%')
    .alignItems(VerticalAlign.Top)
    .padding({ left: HARMONY_SPACING.sideMarginVp, right: 40, top: 6, bottom: 8 })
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
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: 44, top: 22, bottom: 8 })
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
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: 44, top: 14, bottom: 10 })
    } else if (row.kind === 'gap') {
      Row({ space: 8 }) {
        Row().width(48)
        Text(formatTimelineGap(row.gapYears))
          .fontSize(11)
          .fontColor(this.palette.inkThird)
          .padding({ left: 8, right: 8, top: 2, bottom: 2 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.palette.slot)
      }
      .width('100%')
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: 44, top: 6, bottom: 6 })
    } else if (row.kind === 'undated') {
      Row({ space: 8 }) {
        Row().width(48)
        Text(TIMELINE_UNDATED_TEXT)
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(13)
          .fontColor(this.palette.inkThird)
      }
      .width('100%')
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: 44, top: 14, bottom: 4 })
    } else if (row.kind === 'marker') {
      Row({ space: 10 }) {
        Text(row.yearLines !== null && row.yearLines.length > 0 ? row.yearLines[0] : '今')
          .fontSize(12)
          .fontColor(this.palette.seal)
          .width(48)
          .textAlign(TextAlign.End)
        Column().width(8).height(8).borderRadius(4).backgroundColor(this.palette.seal)
        Text('今 · 续书未已')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(14)
          .fontColor(this.palette.inkSecond)
      }
      .width('100%')
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: 44, top: 16, bottom: 32 })
    } else if (row.kind === 'group') {
      this.GroupRowView(row)
    } else {
      this.EntryRowView(row)
    }
  }

  build() {
    Stack({ alignContent: Alignment.TopStart }) {
      Column() {
        // Top bar: left-end throttled year trigger opening redesigned YearSheet
        Row({ space: 10 }) {
          Row({ space: 6 }) {
            Text(this.store.barYearLabel)
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(20)
              .fontColor(this.palette.ink)
            Text('▾')
              .fontSize(14)
              .fontColor(this.palette.seal)
          }
          .padding({ left: 10, right: 12, top: 6, bottom: 6 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.palette.grouped)
          .border({ width: 0.6, color: this.palette.borderRule })
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.store.openYearSheet();
          })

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
          top: 10,
          bottom: 8
        })

        // Inline partial-fallback retry banner when cached or part-0 entries are visible alongside an error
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
              .fontColor(this.palette.seal)
              .onClick(() => {
                this.store.loadTimeline(true);
              })
          }
          .width('100%')
          .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 6, bottom: 6 })
          .backgroundColor(this.palette.grouped)
          .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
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
            Column({ space: 12 }) {
              Text('时间轴暂不可用')
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(20)
                .fontColor(this.palette.ink)
              Text(this.store.errorMessage)
                .fontSize(13)
                .fontColor(this.palette.inkSecond)
                .textAlign(TextAlign.Center)
                .padding({ left: 28, right: 28 })
              Button('重试')
                .type(ButtonType.Capsule)
                .backgroundColor(this.palette.seal)
                .fontColor(this.palette.onSeal)
                .height(38)
                .onClick(() => {
                  this.store.loadTimeline(true);
                })
            }
            .width('100%')
            .height('100%')
            .justifyContent(FlexAlign.Center)
          } else {
            Stack({ alignContent: Alignment.TopStart }) {
              List({ scroller: this.listScroller }) {
                ForEach(this.store.rows.slice(), (row: TimelineRow) => {
                  ListItem() {
                    this.TimelineRowBuilder(row)
                  }
                }, (row: TimelineRow) => `${row.key}_${row.groupExpanded ? '1' : '0'}`)
              }
              .width('100%')
              .height('100%')
              .padding({ top: 38 })
              .onScrollIndex((firstIndex: number) => {
                this.store.updateVisibleRow(firstIndex);
              })
              .onScrollStop(() => {
                this.store.updateVisibleRow(this.store.activeRowIndex, Date.now(), true);
              })

              // Pinned fading dynasty header on Xuan paper
              if (this.store.rows.length > 0) {
                Row({ space: 8 }) {
                  Text(this.store.pinnedEraInfo().name)
                    .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                    .fontSize(16)
                    .fontColor(this.palette.seal)
                  Text(
                    formatTimelineYearRange(
                      this.store.pinnedEraInfo().startYear,
                      this.store.pinnedEraInfo().endYear
                    )
                  )
                    .fontSize(11)
                    .fontColor(this.palette.inkThird)
                  if (this.store.pinnedEraInfo().note !== null) {
                    Text(this.store.pinnedEraInfo().note!)
                      .fontSize(11)
                      .fontColor(this.palette.inkThird)
                  }
                }
                .width('100%')
                .padding({ left: HARMONY_SPACING.sideMarginVp, right: 44, top: 6, bottom: 14 })
                .linearGradient({
                  direction: GradientDirection.Bottom,
                  colors: [
                    [this.palette.paper, 0.0],
                    [this.palette.paper, 0.68],
                    ['#00000000', 1.0]
                  ]
                })
                .hitTestBehavior(HitTestMode.None)
              }
            }
            .width('100%')
            .height('100%')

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
                    .width(26)
                    .height(20)
                    .textAlign(TextAlign.Center)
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
              .padding({ top: 38, bottom: 10, right: 4 })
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
