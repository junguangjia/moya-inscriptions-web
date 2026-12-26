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
  HDS_FLOATING_TAB_CLEARANCE_VP,
  HDS_HEADER_CLEARANCE_VP,
  HDS_INNER_RADIUS_VP,
  HarmonyPalette,
  HdsEmptyStateView,
  buildHdsTitleBarStyle,
  formatProvinceStageBadge,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import { TimelineEntry } from '@artvenn/core-model';
import {
  TIMELINE_UNDATED_TEXT,
  TimelineMark,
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

interface RowPictureDimensions {
  readonly widthVp: number;
  readonly heightVp: number;
}

/**
 * Pure HarmonyOS 6 HDS 39-regime Chronological Timeline (Section F / ArtVenn v0.3):
 * - Continuous `1vp` vertical axis line on `Color.paper` (dashed through `年代不详`),
 *   zero boxed cards around rows.
 * - Left year gutter (`62vp` right-aligned monospaced digits, same year printed ONCE
 *   within a dynasty while every row keeps its exact `AxisMark`).
 * - 4 exact `AxisMark` node shapes:
 *   1. `dot` (exact year): `7×7vp` solid `Color.ink` circle
 *   2. `bar` (date span): `5×26vp` solid `Color.ink` vertical capsule
 *   3. `multi` (multi-period): `5×13vp` top-rounded ink bar dissolving into three `5×2.5vp` ticks (`0.75/0.50/0.25`)
 *   4. `ring` (disputed): `11×11vp` hollow `Color.seal` ring (`1.5vp` vermilion stroke over `Color.paper`)
 * - Uncropped `12vp`-radius `RowPicture` directly on `Color.paper`.
 * - Pinned `28fp` Song dynasty header over `HeldPaper` soft linear fade (`paper -> clear`).
 * - Throttled `<= 2 Hz` top year trigger opening `YearSheet`, 22-glyph right index rail,
 *   and frosted-paper `装裱` `TimelineCardDeck`.
 */
@ComponentV2
export struct TimelineScreen {
  @Param @Require store: TimelineStore;
  @Param calligraphyMode: boolean = true;
  @Param isDark: boolean = false;
  @Param highContrast: boolean = false;
  @Param reduceMotion: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param resolveMediaUrl: (rawSrc: string) => string = (s: string) => s;
  @Param onOpenCatalog: (catalogId: string, titleHint: string) => void = () => {};
  @Param onOpenWork: (workId: string, titleHint: string) => void = () => {};
  @Param onPostToTimelineEntry: (entryId: string, entryTitle: string) => void = () => {};
  @Param onEnableQaShowcase: (() => void) | undefined = undefined;

  @Local private timelineSearchOpen: boolean = false;
  @Local private timelineSearchQuery: string = '';

  private readonly tabNavStack: NavPathStack = new NavPathStack();
  private readonly listScroller: Scroller = new Scroller();

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Computed
  get filteredSearchEntries(): TimelineEntry[] {
    const q = this.timelineSearchQuery.trim().toLowerCase();
    if (q.length === 0) {
      return [];
    }
    const hits: TimelineEntry[] = [];
    for (let i = 0; i < this.store.entries.length; i++) {
      const e = this.store.entries[i];
      if (
        e.title.toLowerCase().indexOf(q) >= 0 ||
        e.fullTitle.toLowerCase().indexOf(q) >= 0 ||
        (e.dateLabel !== null && e.dateLabel.toLowerCase().indexOf(q) >= 0) ||
        (e.polity !== null && e.polity.toLowerCase().indexOf(q) >= 0) ||
        (e.province !== null && e.province.toLowerCase().indexOf(q) >= 0)
      ) {
        hits.push(e);
        if (hits.length >= 40) {
          break;
        }
      }
    }
    return hits;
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

  /**
   * Every dated row keeps its axis node mark even when `yearLines === null`
   * (same year printed once on first row of cluster).
   */
  private resolveVisualMark(row: TimelineRow): TimelineMark {
    if (row.mark !== 'none') {
      return row.mark;
    }
    if (row.year === null) {
      return 'none';
    }
    if (row.kind === 'entry' && row.entry !== undefined) {
      if (row.entry.disputed) {
        return 'ring';
      }
      if (row.entry.precision === 'year') {
        return 'dot';
      }
      return row.entry.precision === 'multi' ? 'multi' : 'bar';
    }
    if (row.kind === 'group') {
      return row.endYear !== null && row.endYear > row.year ? 'bar' : 'dot';
    }
    return 'none';
  }

  private rowPictureDimensions(entry: TimelineEntry): RowPictureDimensions {
    if (entry.media === null || entry.media.width <= 0 || entry.media.height <= 0) {
      const fallback: RowPictureDimensions = { widthVp: 176, heightVp: 216 };
      return fallback;
    }
    const maxW = 244;
    const maxH = 232;
    const ratio = Math.max(0.38, Math.min(3.2, entry.media.width / entry.media.height));
    let w = maxW;
    let h = Math.round(w / ratio);
    if (h > maxH) {
      h = maxH;
      w = Math.max(84, Math.round(h * ratio));
    }
    const resolved: RowPictureDimensions = { widthVp: w, heightVp: Math.max(64, h) };
    return resolved;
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
  AxisColumn(row: TimelineRow, minHeightVp: number) {
    Stack({ alignContent: Alignment.Top }) {
      // Continuous 1vp vertical axis line (solid for dated rows; dashed ticks for undated rows)
      if (row.year !== null || row.kind === 'gap' || row.kind === 'marker') {
        Column()
          .width(1)
          .constraintSize({ minHeight: minHeightVp })
          .height('100%')
          .backgroundColor(this.palette.borderRule)
      } else {
        Column({ space: 4 }) {
          Column().width(1).height(3).backgroundColor(this.palette.inkThird).opacity(0.6)
          Column().width(1).height(3).backgroundColor(this.palette.inkThird).opacity(0.6)
          Column().width(1).height(3).backgroundColor(this.palette.inkThird).opacity(0.6)
          Column().width(1).height(3).backgroundColor(this.palette.inkThird).opacity(0.6)
          Column().width(1).height(3).backgroundColor(this.palette.inkThird).opacity(0.6)
          Column().width(1).height(3).backgroundColor(this.palette.inkThird).opacity(0.6)
        }
        .padding({ top: 4 })
      }

      // 4 exact node marks centered on x = axis at y = 7vp from row top
      if (this.resolveVisualMark(row) === 'ring') {
        Column()
          .width(11)
          .height(11)
          .borderRadius(5.5)
          .backgroundColor(this.palette.paper)
          .border({ width: 1.5, color: this.palette.seal })
          .margin({ top: 6 })
      } else if (this.resolveVisualMark(row) === 'dot') {
        Column()
          .width(7)
          .height(7)
          .borderRadius(3.5)
          .backgroundColor(row.kind === 'marker' ? this.palette.seal : this.palette.ink)
          .margin({ top: 8 })
      } else if (this.resolveVisualMark(row) === 'bar') {
        Column()
          .width(5)
          .height(26)
          .borderRadius(2.5)
          .backgroundColor(this.palette.ink)
          .margin({ top: 6 })
      } else if (this.resolveVisualMark(row) === 'multi') {
        Column({ space: 2 }) {
          Column()
            .width(5)
            .height(13)
            .borderRadius({ topLeft: 2.5, topRight: 2.5, bottomLeft: 1, bottomRight: 1 })
            .backgroundColor(this.palette.ink)
          Column().width(5).height(2.5).borderRadius(1).backgroundColor(this.palette.ink).opacity(0.75)
          Column().width(5).height(2.5).borderRadius(1).backgroundColor(this.palette.ink).opacity(0.50)
          Column().width(5).height(2.5).borderRadius(1).backgroundColor(this.palette.ink).opacity(0.25)
        }
        .padding({ top: 1, bottom: 1 })
        .backgroundColor(this.palette.paper)
        .margin({ top: 6 })
      }
    }
    .width(20)
  }

  @Builder
  YearGutter(row: TimelineRow) {
    Column({ space: 1 }) {
      if (row.yearLines !== null) {
        ForEach(row.yearLines.slice(), (line: string, idx: number) => {
          Text(line)
            .fontSize(12)
            .fontColor(row.kind === 'marker' ? this.palette.seal : (idx === 0 ? this.palette.inkSecond : this.palette.inkThird))
            .textAlign(TextAlign.End)
            .width('100%')
        }, (line: string, idx: number) => `${row.key}_yl_${idx}_${line}`)
      }
    }
    .width(62)
    .alignItems(HorizontalAlign.End)
    .padding({ top: 4 })
  }

  @Builder
  EntryRowView(row: TimelineRow) {
    if (row.entry !== undefined) {
      Row({ space: 8 }) {
        this.YearGutter(row)
        this.AxisColumn(row, row.entry.media !== null ? 168 : 64)

        // Direct unframed literary entry on Color.paper (18vp right of axis)
        Column({ space: 5 }) {
          Row({ space: 6 }) {
            Text(row.entry.title)
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(18)
              .lineHeight(24)
              .fontColor(this.palette.ink)
              .maxLines(2)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
              .constraintSize({ maxWidth: '82%' })

            if (row.entry.disputed) {
              Text('异说')
                .fontSize(10)
                .fontWeight(FontWeight.Medium)
                .fontColor(this.palette.seal)
                .padding({ left: 6, right: 6, top: 2, bottom: 2 })
                .borderRadius(HARMONY_RADII.sealStampVp)
                .backgroundColor(this.palette.sealWash)
                .border({ width: 0.6, color: this.palette.seal })
            } else if (row.entry.precision === 'multi') {
              Text('多期')
                .fontSize(10)
                .fontColor(this.palette.inkSecond)
                .padding({ left: 6, right: 6, top: 2, bottom: 2 })
                .borderRadius(HARMONY_RADII.sealStampVp)
                .backgroundColor(this.palette.slot)
            }
          }
          .width('100%')
          .alignItems(VerticalAlign.Center)

          if (timelineEntryMetaLine(row.entry, this.store.postCountFor(row.entry.id)).length > 0) {
            Text(timelineEntryMetaLine(row.entry, this.store.postCountFor(row.entry.id)))
              .fontSize(12)
              .fontColor(this.palette.inkSecond)
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
              .width('100%')
          }

          // Uncropped 12vp-radius RowPicture directly on Color.paper
          if (row.entry.media !== null) {
            Stack({ alignContent: Alignment.TopEnd }) {
              if (this.resolveMediaUrl(row.entry.media.src).length > 0) {
                Image(this.resolveMediaUrl(row.entry.media.src))
                  .width(this.rowPictureDimensions(row.entry).widthVp)
                  .height(this.rowPictureDimensions(row.entry).heightVp)
                  .objectFit(ImageFit.Contain)
                  .backgroundColor(this.palette.mat)
              } else {
                ArtVennArtworkPlate({
                  itemId: row.entry.catalogId ?? row.entry.id,
                  mediaId: row.entry.id,
                  title: row.entry.title,
                  subtitle: timelineEraInfo(row.era).name,
                  isDark: this.isDark,
                  allowQaShowcase: this.qaShowcaseEnabled
                })
                  .width(this.rowPictureDimensions(row.entry).widthVp)
                  .height(this.rowPictureDimensions(row.entry).heightVp)
              }
              if (row.entry.province !== null && formatProvinceStageBadge(row.entry.province).length > 0) {
                Text(formatProvinceStageBadge(row.entry.province))
                  .fontSize(10)
                  .fontColor('#F4F0E6')
                  .padding({ left: 6, right: 6, top: 2, bottom: 2 })
                  .borderRadius(6)
                  .backgroundColor('#7A1B1A17')
                  .margin({ top: 7, right: 7 })
              }
            }
            .width(this.rowPictureDimensions(row.entry).widthVp)
            .height(this.rowPictureDimensions(row.entry).heightVp)
            .borderRadius(12)
            .clip(true)
            .margin({ top: 4 })
          }
        }
        .layoutWeight(1)
        .padding({ left: 8, bottom: 26 })
        .alignItems(HorizontalAlign.Start)
        .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.98 })
      }
      .width('100%')
      .alignItems(VerticalAlign.Top)
      .padding({ left: 8, right: 34 })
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
    Row({ space: 8 }) {
      this.YearGutter(row)
      this.AxisColumn(row, 68)

      Column({ space: 8 }) {
        Row({ space: 8 }) {
          Text(row.groupTitle ?? '')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(17)
            .fontColor(this.palette.ink)
            .layoutWeight(1)

          Row({ space: 4 }) {
            Text(`${row.groupEntries?.length ?? 0} 件`)
              .fontSize(12)
              .fontWeight(FontWeight.Medium)
              .fontColor(this.palette.inkSecond)
            SymbolGlyph(row.groupExpanded ? $r('sys.symbol.chevron_down') : $r('sys.symbol.chevron_right'))
              .fontSize(12)
              .fontColor([this.palette.inkSecond])
          }
          .padding({ left: 9, right: 9, top: 4, bottom: 4 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.palette.grouped)
        }
        .width('100%')
        .onClick(() => {
          if (row.groupKey !== undefined) {
            ArtVennHaptics.trigger('selection_tick');
            this.store.toggleGroupExpanded(row.groupKey);
          }
        })

        if (!row.groupExpanded && row.groupSummary !== undefined) {
          Text(row.groupSummary)
            .fontSize(13)
            .lineHeight(19)
            .fontColor(this.palette.inkSecond)
            .maxLines(2)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .width('100%')
            .onClick(() => {
              if (row.groupKey !== undefined) {
                ArtVennHaptics.trigger('selection_tick');
                this.store.toggleGroupExpanded(row.groupKey);
              }
            })
        } else if (row.groupExpanded && row.groupEntries !== undefined) {
          Column({ space: 6 }) {
            ForEach(row.groupEntries.slice(), (item: TimelineEntry) => {
              Row() {
                Column({ space: 2 }) {
                  Text(item.title)
                    .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                    .fontSize(15)
                    .fontColor(this.palette.ink)
                  if (timelineEntryMetaLine(item, this.store.postCountFor(item.id)).length > 0) {
                    Text(timelineEntryMetaLine(item, this.store.postCountFor(item.id)))
                      .fontSize(12)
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
              .padding({ left: 12, right: 12, top: 9, bottom: 9 })
              .borderRadius(10)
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
      .padding({ left: 8, bottom: 24 })
    }
    .width('100%')
    .alignItems(VerticalAlign.Top)
    .padding({ left: 8, right: 34 })
  }

  @Builder
  TimelineRowBuilder(row: TimelineRow) {
    if (row.kind === 'head') {
      Column({ space: 4 }) {
        Row({ space: 10 }) {
          Text(timelineEraInfo(row.era).name)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(26)
            .fontColor(this.palette.ink)
          Text(formatTimelineYearRange(timelineEraInfo(row.era).startYear, timelineEraInfo(row.era).endYear))
            .fontSize(12)
            .fontColor(this.palette.inkThird)
            .margin({ top: 8 })
        }
        if (timelineEraInfo(row.era).note !== null) {
          Text(timelineEraInfo(row.era).note!)
            .fontSize(12)
            .fontColor(this.palette.inkThird)
        }
      }
      .width('100%')
      .alignItems(HorizontalAlign.Start)
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: 42, top: 24, bottom: 12 })
    } else if (row.kind === 'empty') {
      Row({ space: 10 }) {
        Text(timelineEraInfo(row.era).name)
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(20)
          .fontColor(this.palette.inkSecond)
        Text(formatTimelineYearRange(timelineEraInfo(row.era).startYear, timelineEraInfo(row.era).endYear))
          .fontSize(12)
          .fontColor(this.palette.inkThird)
      }
      .width('100%')
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: 42, top: 16, bottom: 12 })
    } else if (row.kind === 'gap') {
      Row({ space: 8 }) {
        Row().width(62)
        this.AxisColumn(row, 34)
        Text(formatTimelineGap(row.gapYears))
          .fontSize(12)
          .fontColor(this.palette.inkThird)
          .padding({ left: 8, top: 6, bottom: 18 })
      }
      .width('100%')
      .alignItems(VerticalAlign.Top)
      .padding({ left: 8, right: 34 })
    } else if (row.kind === 'undated') {
      Row({ space: 8 }) {
        Row().width(62)
        this.AxisColumn(row, 32)
        Text(TIMELINE_UNDATED_TEXT)
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(13)
          .fontColor(this.palette.inkThird)
          .padding({ left: 8, top: 6, bottom: 10 })
      }
      .width('100%')
      .alignItems(VerticalAlign.Top)
      .padding({ left: 8, right: 34 })
    } else if (row.kind === 'marker') {
      Row({ space: 8 }) {
        this.YearGutter(row)
        this.AxisColumn(row, 40)
        Text('今 · 续书未已')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(15)
          .fontColor(this.palette.inkSecond)
          .padding({ left: 8, top: 2, bottom: 28 })
      }
      .width('100%')
      .alignItems(VerticalAlign.Top)
      .padding({ left: 8, right: 34 })
    } else if (row.kind === 'group') {
      this.GroupRowView(row)
    } else {
      this.EntryRowView(row)
    }
  }

  @Builder
  TimelineSearchPane() {
    Column({ space: 10 }) {
      Row({ space: 8 }) {
        SymbolGlyph($r('sys.symbol.magnifyingglass'))
          .fontSize(16)
          .fontColor([this.palette.inkThird])
        TextInput({ placeholder: '检索词条、政权、年号或省份', text: this.timelineSearchQuery })
          .fontSize(15)
          .fontColor(this.palette.ink)
          .placeholderColor(this.palette.inkThird)
          .caretColor(this.palette.seal)
          .backgroundColor(Color.Transparent)
          .layoutWeight(1)
          .height(38)
          .onChange((v: string) => {
            this.timelineSearchQuery = v;
          })
        Text('取消')
          .fontSize(14)
          .fontColor(this.palette.ink)
          .onClick(() => {
            this.timelineSearchOpen = false;
            this.timelineSearchQuery = '';
          })
      }
      .width('100%')
      .height(40)
      .padding({ left: 14, right: 14 })
      .borderRadius(HARMONY_RADII.inputFieldVp)
      .backgroundColor(this.palette.grouped)

      List({ space: 10 }) {
        ForEach(this.filteredSearchEntries, (entry: TimelineEntry) => {
          ListItem() {
            Row({ space: 10 }) {
              Column({ space: 3 }) {
                Text(entry.title)
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(17)
                  .fontColor(this.palette.ink)
                Text(timelineEntryMetaLine(entry, this.store.postCountFor(entry.id)))
                  .fontSize(12)
                  .fontColor(this.palette.inkSecond)
              }
              .alignItems(HorizontalAlign.Start)
              .layoutWeight(1)

              SymbolGlyph($r('sys.symbol.chevron_right'))
                .fontSize(13)
                .fontColor([this.palette.inkThird])
            }
            .width('100%')
            .padding({ top: 8, bottom: 10 })
            .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.timelineSearchOpen = false;
              this.store.openCardDeckForEntry(entry.id);
            })
          }
        }, (entry: TimelineEntry) => `tl_sr_${entry.id}`)
      }
      .width('100%')
      .layoutWeight(1)
    }
    .width('100%')
    .layoutWeight(1)
    .padding({
      left: HARMONY_SPACING.sideMarginVp,
      right: HARMONY_SPACING.sideMarginVp,
      bottom: HDS_FLOATING_TAB_CLEARANCE_VP
    })
  }

  build() {
    Stack({ alignContent: Alignment.TopStart }) {
      HdsNavigation(this.tabNavStack) {
        Column() {
          // Leading throttled YearButton (`前219 年 ▾`) + trailing status
          Row({ space: 10 }) {
            Row({ space: 5 }) {
              Text(this.store.barYearLabel)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(16)
                .fontWeight(FontWeight.Medium)
                .fontColor(this.palette.ink)
              Text('▾')
                .fontSize(13)
                .fontColor(this.palette.seal)
            }
            .height(34)
            .padding({ left: 12, right: 12 })
            .borderRadius(HARMONY_RADII.capsuleVp)
            .backgroundColor(this.palette.grouped)
            .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.96 })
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
            top: 64,
            bottom: 4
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
            .margin({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, bottom: 4 })
            .borderRadius(HDS_INNER_RADIUS_VP)
            .backgroundColor(this.palette.raised)
          }

          if (this.timelineSearchOpen) {
            this.TimelineSearchPane()
          } else {
            // Main chronological axis stage with pinned HeldPaper DynastyHeader & right 22-glyph index rail
            Stack({ alignContent: Alignment.TopStart }) {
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
                  ForEach(this.store.rows.slice(), (row: TimelineRow, rowIdx: number) => {
                    ListItem() {
                      if (rowIdx === 0 && row.kind === 'head') {
                        // First era heading is already displayed by the pinned HeldPaper DynastyHeader directly above
                        Row().width('100%').height(46)
                      } else {
                        this.TimelineRowBuilder(row)
                      }
                    }
                  }, (row: TimelineRow, rowIdx: number) => `${rowIdx}_${row.key}_${row.groupExpanded ? '1' : '0'}`)

                  ListItem() {
                    Row().width('100%').height(HDS_FLOATING_TAB_CLEARANCE_VP)
                  }
                }
                .width('100%')
                .height('100%')
                .edgeEffect(EdgeEffect.Spring)
                .scrollBar(BarState.Off)
                .onScrollIndex((firstIndex: number) => {
                  this.store.updateVisibleRow(firstIndex);
                })
                .onScrollStop(() => {
                  this.store.updateVisibleRow(this.store.activeRowIndex, Date.now(), true);
                })

                // Pinned DynastyHeader backed by HeldPaper linear fade (zero hard rule!)
                if (this.store.rows.length > 0) {
                  Column() {
                    Row({ space: 10 }) {
                      Text(this.store.pinnedEraInfo().name)
                        .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                        .fontSize(28)
                        .fontColor(this.palette.ink)
                      Text(
                        formatTimelineYearRange(
                          this.store.pinnedEraInfo().startYear,
                          this.store.pinnedEraInfo().endYear
                        )
                      )
                        .fontSize(12)
                        .fontColor(this.palette.inkThird)
                        .margin({ top: 8 })
                    }
                    .width('100%')
                    .padding({ left: HARMONY_SPACING.sideMarginVp, right: 36, top: 4, bottom: 4 })
                    .backgroundColor(this.palette.paper)

                    // 20vp soft HeldPaper fade (`paper -> clear`)
                    Row()
                      .width('100%')
                      .height(20)
                      .linearGradient({
                        angle: 180,
                        colors: [
                          [this.palette.paper, 0.0],
                          [this.isDark ? '#0024231F' : '#00F4F0E6', 1.0]
                        ]
                      })
                  }
                  .width('100%')
                  .hitTestBehavior(HitTestMode.None)
                }

                // Right-edge 22-glyph dynasty section index rail
                if (this.store.railCells.length > 0) {
                  Row() {
                    Blank()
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
                          .height(17)
                          .textAlign(TextAlign.Center)
                          .borderRadius(8.5)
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
                    .padding({ top: 10, bottom: HDS_FLOATING_TAB_CLEARANCE_VP, right: 4 })
                    .height('100%')
                    .justifyContent(FlexAlign.SpaceBetween)
                  }
                  .width('100%')
                  .height('100%')
                  .hitTestBehavior(HitTestMode.Transparent)
                }
              }
            }
            .width('100%')
            .layoutWeight(1)
          }
        }
        .width('100%')
        .height('100%')
        .backgroundColor(this.palette.paper)
      }
      .mode(NavigationMode.Stack)
      .titleMode(HdsNavigationTitleMode.MINI)
      .hideBackButton(true)
      .titleBar({
        style: buildHdsTitleBarStyle(this.palette, this.isDark, this.highContrast),
        content: {
          title: {
            mainTitle: '时间轴'
          },
          menu: {
            value: [
              {
                content: {
                  label: '检索词条',
                  icon: new SymbolGlyphModifier($r('sys.symbol.magnifyingglass')).fontColor([this.palette.ink]),
                  action: () => {
                    ArtVennHaptics.trigger('selection_tick');
                    this.timelineSearchOpen = !this.timelineSearchOpen;
                  }
                }
              },
              {
                content: {
                  label: '纪年',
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
        showClose: false,
        backgroundColor: this.palette.paper,
        dragBar: true,
        onDisappear: () => {
          this.store.closeYearSheet();
        }
      })

      // Frosted-paper mounted `装裱` card deck overlay
      if (this.store.deckOpen) {
        TimelineCardDeck({
          store: this.store,
          calligraphyMode: this.calligraphyMode,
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
