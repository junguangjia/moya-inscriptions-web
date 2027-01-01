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
  HARMONY_RADII,
  HDS_CARD_RADIUS_VP,
  HDS_INNER_RADIUS_VP,
  HarmonyPalette,
  HdsCircularIconButton,
  HdsEmptyStateView,
  buildHdsTitleBarStyle,
  buildOverlayScaleTransition,
  formatProvinceStageBadge,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import { PublishedWorkItem, TimelineEntry } from '@artvenn/core-model';
import {
  TIMELINE_UNDATED_TEXT,
  TimelineMark,
  TimelineRailCell,
  TimelineRow,
  formatTimelineGap,
  formatTimelineYearRange,
  timelineEntryDateText,
  timelineEntryMetaLine,
  timelineEraInfo,
  timelineEraOf,
  timelinePostCountText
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
  @Local private railHeightVp: number = 420;
  @Local private measuredWidthVp: number = 0;
  @Local private splitSelectedEntryId: string = '';
  private lastScrubbedRailIdx: number = -1;
  private lastLoadedSplitEntryId: string = '';

  private readonly tabNavStack: NavPathStack = new NavPathStack();
  private readonly listScroller: Scroller = new Scroller();

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Computed
  get effectiveWidthVp(): number {
    return this.measuredWidthVp > 180 ? this.measuredWidthVp : ART_VENN_ADAPTIVE.contentWidthVp;
  }

  /** Unfolded foldable / tablet Two-Pane Chronology (`左轴右卷` — axis on left, live mounted dossier on right). */
  @Computed
  get useSplitChronology(): boolean {
    const hover = ART_VENN_ADAPTIVE.isHoverMode;
    return !hover && this.effectiveWidthVp >= 560;
  }

  private effectiveLeftPadVp(): number {
    const leftCutout = ART_VENN_ADAPTIVE.useVerticalTabRail ? 0 : ART_VENN_WINDOW_INSETS.leftVp;
    return Math.max(ART_VENN_ADAPTIVE.sideMarginVp, leftCutout);
  }

  private effectiveGutterLeftPadVp(): number {
    const leftCutout = ART_VENN_ADAPTIVE.useVerticalTabRail ? 0 : ART_VENN_WINDOW_INSETS.leftVp;
    return Math.max(8, leftCutout);
  }

  private effectiveRightPadVp(): number {
    return Math.max(ART_VENN_ADAPTIVE.sideMarginVp, ART_VENN_WINDOW_INSETS.rightVp);
  }

  private railGlyphFontSizeFp(): number {
    const bottomPad = Math.max(4, ART_VENN_WINDOW_INSETS.floatingTabClearanceVp - 4);
    const usableH = Math.max(88, this.railHeightVp - 4 - bottomPad);
    if (usableH < 280) {
      return 8.5;
    }
    if (usableH < 360) {
      return 9.5;
    }
    return 10.5;
  }

  @Computed
  get splitSelectedEntry(): TimelineEntry | undefined {
    const list = this.store.entries;
    if (list.length === 0) {
      return undefined;
    }
    if (this.splitSelectedEntryId.length > 0) {
      for (let i = 0; i < list.length; i++) {
        if (list[i].id === this.splitSelectedEntryId) {
          return list[i];
        }
      }
    }
    const activeRow = this.store.rows[this.store.activeRowIndex];
    if (activeRow !== undefined && activeRow.entry !== undefined) {
      return activeRow.entry;
    }
    return list[0];
  }

  private ensureSplitEntryPostsLoaded(): void {
    if (!this.useSplitChronology || this.store.deckOpen) {
      return;
    }
    const entry = this.splitSelectedEntry;
    if (entry !== undefined && (this.lastLoadedSplitEntryId !== entry.id || this.store.deckPostsEntryId !== entry.id)) {
      this.lastLoadedSplitEntryId = entry.id;
      this.store.loadDeckEntryPosts(entry.id, true);
    }
  }

  aboutToAppear(): void {
    this.ensureSplitEntryPostsLoaded();
  }

  @Monitor('useSplitChronology', 'store.entries.length', 'store.deckOpen', 'store.activeRowIndex')
  onSplitChronologyReady(): void {
    this.ensureSplitEntryPostsLoaded();
  }

  private selectEntryFromTimeline(entry: TimelineEntry): void {
    ArtVennHaptics.trigger('selection_tick');
    if (this.useSplitChronology) {
      this.splitSelectedEntryId = entry.id;
      if (this.lastLoadedSplitEntryId !== entry.id || this.store.deckPostsEntryId !== entry.id) {
        this.lastLoadedSplitEntryId = entry.id;
        this.store.loadDeckEntryPosts(entry.id, true);
      }
    } else {
      this.store.openCardDeckForEntry(entry.id);
    }
  }

  private stepSplitSelectedEntry(delta: number): void {
    const active = this.splitSelectedEntry;
    if (active === undefined || this.store.rows.length === 0) {
      return;
    }
    const ordered: TimelineEntry[] = [];
    const rowByEntryId: Map<string, number> = new Map<string, number>();
    for (let i = 0; i < this.store.rows.length; i++) {
      const row = this.store.rows[i];
      if (row.kind === 'entry' && row.entry !== undefined) {
        ordered.push(row.entry);
        rowByEntryId.set(row.entry.id, i);
      } else if (row.kind === 'group' && row.groupEntries !== undefined) {
        for (let j = 0; j < row.groupEntries.length; j++) {
          ordered.push(row.groupEntries[j]);
          rowByEntryId.set(row.groupEntries[j].id, i);
        }
      }
    }
    let idx = -1;
    for (let i = 0; i < ordered.length; i++) {
      if (ordered[i].id === active.id) {
        idx = i;
        break;
      }
    }
    if (idx < 0) {
      return;
    }
    const nextIdx = Math.max(0, Math.min(ordered.length - 1, idx + delta));
    if (nextIdx !== idx) {
      const nextEntry = ordered[nextIdx];
      this.selectEntryFromTimeline(nextEntry);
      const targetRow = rowByEntryId.get(nextEntry.id);
      if (targetRow !== undefined) {
        this.listScroller.scrollToIndex(targetRow, true);
      }
    }
  }

  private splitEntryDetailMeta(entry: TimelineEntry): string {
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
    if (this.timelineSearchOpen) {
      this.timelineSearchOpen = false;
      this.timelineSearchQuery = '';
    }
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
   * Formats the top-bar year trigger without repeating the dynasty name already
   * printed 8vp below in the 28fp pinned DynastyHeader (`约前1200 年`, `前219 年`, `148 年`).
   */
  private barYearTriggerText(): string {
    const raw = this.store.barYearLabel.trim();
    const dotIdx = raw.indexOf(' · ');
    const head = dotIdx > 0 ? raw.slice(0, dotIdx).trim() : raw;
    if (head.length === 0) {
      return '纪年';
    }
    const hasDigit = /[0-9]/.test(head);
    if (hasDigit && !head.endsWith('年')) {
      return `${head} 年`;
    }
    return head;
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
    const maxW = this.useSplitChronology ? 168 : 244;
    const maxH = this.useSplitChronology ? 160 : 232;
    if (entry.media === null || entry.media.width <= 0 || entry.media.height <= 0) {
      const fallback: RowPictureDimensions = { widthVp: Math.min(176, maxW), heightVp: Math.min(216, maxH) };
      return fallback;
    }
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
      onJumped: (_rowIdx: number) => {
        // `store.jumpToRowIndex` increments `jumpRevision`, which scrolls `listScroller` once.
      }
    })
  }

  @Builder
  AxisMarkNodeOverlay(row: TimelineRow) {
    // 4 exact node marks centered directly over the continuous 1vp left border (`x = 0.5vp`)
    if (this.resolveVisualMark(row) === 'ring') {
      Column()
        .width(11)
        .height(11)
        .borderRadius(5.5)
        .backgroundColor(this.palette.paper)
        .border({ width: 1.5, color: this.palette.seal })
        .offset({ x: -5, y: 6 })
        .hitTestBehavior(HitTestMode.None)
    } else if (this.resolveVisualMark(row) === 'dot') {
      Column()
        .width(7)
        .height(7)
        .borderRadius(3.5)
        .backgroundColor(row.kind === 'marker' ? this.palette.seal : this.palette.ink)
        .offset({ x: -3, y: 8 })
        .hitTestBehavior(HitTestMode.None)
    } else if (this.resolveVisualMark(row) === 'bar') {
      Column()
        .width(5)
        .height(26)
        .borderRadius(2.5)
        .backgroundColor(this.palette.ink)
        .offset({ x: -2, y: 6 })
        .hitTestBehavior(HitTestMode.None)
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
      .offset({ x: -2, y: 6 })
      .hitTestBehavior(HitTestMode.None)
    }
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
    .padding({ top: 4, right: 10 })
  }

  @Builder
  EntryRowView(row: TimelineRow) {
    if (row.entry !== undefined) {
      Row({ space: 0 }) {
        this.YearGutter(row)

        // Right column carries the continuous 1vp left axis border spanning 100% of row height!
        Stack({ alignContent: Alignment.TopStart }) {
          Column({ space: 5 }) {
            Row({ space: 6 }) {
              Text(row.entry.title)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(18)
                .lineHeight(24)
                .fontColor(this.palette.ink)
                .maxLines(2)
                .textOverflow({ overflow: TextOverflow.Ellipsis })
                .flexShrink(1)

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
                    .backgroundColor('#A81A1917')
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
          .width('100%')
          .padding({ left: 16, bottom: 26 })
          .border({
            width: { left: 1 },
            color: row.year === null ? this.palette.inkThird : this.palette.borderRule,
            style: row.year === null ? BorderStyle.Dashed : BorderStyle.Solid
          })
          .alignItems(HorizontalAlign.Start)
          .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.98 })

          this.AxisMarkNodeOverlay(row)
        }
        .layoutWeight(1)
      }
      .width('100%')
      .alignItems(VerticalAlign.Top)
      .padding({
        left: this.effectiveGutterLeftPadVp(),
        right: Math.max(28, 24 + ART_VENN_WINDOW_INSETS.rightVp)
      })
      .backgroundColor(
        this.useSplitChronology && this.splitSelectedEntry?.id === row.entry.id
          ? this.palette.selected
          : Color.Transparent
      )
      .borderRadius(this.useSplitChronology ? 12 : 0)
      .onClick(() => {
        if (row.entry !== undefined) {
          this.selectEntryFromTimeline(row.entry);
        }
      })
    }
  }

  @Builder
  GroupRowView(row: TimelineRow) {
    Row({ space: 0 }) {
      this.YearGutter(row)

      Stack({ alignContent: Alignment.TopStart }) {
        Column({ space: 8 }) {
          Row({ space: 8 }) {
            Text(row.groupTitle ?? '')
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(17)
              .fontColor(this.palette.ink)
              .maxLines(2)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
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
                  this.selectEntryFromTimeline(item);
                })
              }, (item: TimelineEntry) => `grp_item_${item.id}`)
            }
            .width('100%')
          }
        }
        .width('100%')
        .padding({ left: 16, bottom: 24 })
        .border({ width: { left: 1 }, color: this.palette.borderRule })

        this.AxisMarkNodeOverlay(row)
      }
      .layoutWeight(1)
    }
    .width('100%')
    .alignItems(VerticalAlign.Top)
    .padding({
      left: this.effectiveGutterLeftPadVp(),
      right: Math.max(28, 24 + ART_VENN_WINDOW_INSETS.rightVp)
    })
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
            .textShadow(ArtVennFontRegistry.computeHairlineShadow(26, this.palette.ink))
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
      .padding({
        left: this.effectiveLeftPadVp(),
        right: Math.max(34, 28 + ART_VENN_WINDOW_INSETS.rightVp),
        top: 24,
        bottom: 12
      })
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
      .padding({
        left: this.effectiveLeftPadVp(),
        right: Math.max(34, 28 + ART_VENN_WINDOW_INSETS.rightVp),
        top: 16,
        bottom: 12
      })
    } else if (row.kind === 'gap') {
      Row({ space: 0 }) {
        Row().width(62)
        Text(formatTimelineGap(row.gapYears))
          .fontSize(12)
          .fontColor(this.palette.inkThird)
          .padding({ left: 16, top: 6, bottom: 18 })
          .border({ width: { left: 1 }, color: this.palette.borderRule })
          .layoutWeight(1)
      }
      .width('100%')
      .alignItems(VerticalAlign.Top)
      .padding({
        left: this.effectiveGutterLeftPadVp(),
        right: Math.max(28, 24 + ART_VENN_WINDOW_INSETS.rightVp)
      })
    } else if (row.kind === 'undated') {
      Row({ space: 0 }) {
        Row().width(62)
        Text(TIMELINE_UNDATED_TEXT)
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(13)
          .fontColor(this.palette.inkThird)
          .padding({ left: 16, top: 6, bottom: 10 })
          .border({ width: { left: 1 }, color: this.palette.inkThird, style: BorderStyle.Dashed })
          .layoutWeight(1)
      }
      .width('100%')
      .alignItems(VerticalAlign.Top)
      .padding({
        left: this.effectiveGutterLeftPadVp(),
        right: Math.max(28, 24 + ART_VENN_WINDOW_INSETS.rightVp)
      })
    } else if (row.kind === 'marker') {
      Row({ space: 0 }) {
        this.YearGutter(row)
        Stack({ alignContent: Alignment.TopStart }) {
          Text('今 · 续书未已')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(15)
            .fontColor(this.palette.inkSecond)
            .padding({ left: 16, top: 2, bottom: 28 })
            .border({ width: { left: 1 }, color: this.palette.borderRule })
            .width('100%')
          this.AxisMarkNodeOverlay(row)
        }
        .layoutWeight(1)
      }
      .width('100%')
      .alignItems(VerticalAlign.Top)
      .padding({
        left: this.effectiveGutterLeftPadVp(),
        right: Math.max(28, 24 + ART_VENN_WINDOW_INSETS.rightVp)
      })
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
          .id('timeline_search_input')
          .fontSize(15)
          .fontColor(this.palette.ink)
          .placeholderColor(this.palette.inkThird)
          .caretColor(this.palette.seal)
          .backgroundColor(Color.Transparent)
          .layoutWeight(1)
          .height(38)
          .focusable(true)
          .defaultFocus(true)
          .enableKeyboardOnFocus(true)
          .onAppear(() => {
            try {
              this.getUIContext().getFocusController().requestFocus('timeline_search_input');
            } catch {
              // Safe fallback in headless unit-test hosts
            }
          })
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
              this.timelineSearchOpen = false;
              this.timelineSearchQuery = '';
              this.selectEntryFromTimeline(entry);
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
      left: this.effectiveLeftPadVp(),
      right: this.effectiveRightPadVp(),
      bottom: ART_VENN_WINDOW_INSETS.floatingTabClearanceVp
    })
  }

  private scrubRailAtLocalY(localY: number): void {
    const count = this.store.railCells.length;
    if (count === 0) {
      return;
    }
    const bottomPad = Math.max(4, ART_VENN_WINDOW_INSETS.floatingTabClearanceVp - 4);
    const usableH = Math.max(88, this.railHeightVp - 4 - bottomPad);
    const idx = Math.max(0, Math.min(count - 1, Math.floor((localY - 4) / (usableH / count))));
    if (idx !== this.lastScrubbedRailIdx) {
      this.lastScrubbedRailIdx = idx;
      const cell = this.store.railCells[idx];
      ArtVennHaptics.trigger('selection_tick');
      if (cell.eras.length > 0) {
        this.store.jumpToEra(cell.eras[0]);
      } else {
        this.store.jumpToRowIndex(cell.firstRow);
      }
    }
  }

  @Builder
  SplitChronologyMountedPane(entry: TimelineEntry) {
    Column({ space: 0 }) {
      Scroll() {
        Column({ space: 16 }) {
          // Header: Entry Title + Stamps + Metadata + Full Deck expand
          Row({ space: 10 }) {
            Column({ space: 4 }) {
              Row({ space: 6 }) {
                Text(entry.fullTitle)
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(22)
                  .lineHeight(30)
                  .fontColor(this.palette.ink)
                  .maxLines(2)
                  .textOverflow({ overflow: TextOverflow.Ellipsis })
                  .flexShrink(1)

                if (entry.disputed) {
                  Text('异说')
                    .fontSize(10)
                    .fontColor(this.palette.seal)
                    .padding({ left: 6, right: 6, top: 2, bottom: 2 })
                    .borderRadius(HARMONY_RADII.sealStampVp)
                    .backgroundColor(this.palette.sealWash)
                } else if (entry.precision === 'multi') {
                  Text('多期')
                    .fontSize(10)
                    .fontColor(this.palette.inkSecond)
                    .padding({ left: 6, right: 6, top: 2, bottom: 2 })
                    .borderRadius(HARMONY_RADII.sealStampVp)
                    .backgroundColor(this.palette.slot)
                }
              }
              .width('100%')

              if (this.splitEntryDetailMeta(entry).length > 0) {
                Text(this.splitEntryDetailMeta(entry))
                  .fontSize(12.5)
                  .fontColor(this.palette.inkSecond)
                  .width('100%')
              }
            }
            .layoutWeight(1)
            .alignItems(HorizontalAlign.Start)

            HdsCircularIconButton({
              symbol: $r('sys.symbol.rectangle_stack'),
              label: '全屏装裱卡组',
              isDark: this.isDark,
              buttonSizeVp: 34,
              iconSizeFp: 15,
              onTap: () => {
                ArtVennHaptics.trigger('selection_tick');
                this.store.openCardDeckForEntry(entry.id);
              }
            })
          }
          .width('100%')

          // Mounted 3:4 Artwork Window (`装裱`)
          Stack({ alignContent: Alignment.Center }) {
            if (entry.media !== null) {
              if (this.resolveMediaUrl(entry.media.src).length > 0) {
                Image(this.resolveMediaUrl(entry.media.src))
                  .width('100%')
                  .height('100%')
                  .objectFit(ImageFit.Contain)
                  .backgroundColor(this.palette.mat)
              } else {
                ArtVennArtworkPlate({
                  itemId: entry.catalogId ?? entry.id,
                  mediaId: entry.id,
                  title: entry.fullTitle,
                  subtitle: timelineEraInfo(timelineEraOf(entry.chapter, entry.polity)).name,
                  isDark: this.isDark,
                  allowQaShowcase: this.qaShowcaseEnabled
                })
                  .width('100%')
                  .height('100%')
              }
            } else {
              Row({ space: 18 }) {
                if (entry.holder !== null) {
                  Text(entry.holder)
                    .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                    .fontSize(14)
                    .lineHeight(20)
                    .fontColor(this.palette.inkThird)
                    .width(20)
                }
                Text(entry.fullTitle)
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
          .aspectRatio(0.86)
          .constraintSize({ maxHeight: 340 })
          .borderRadius(12)
          .clip(true)
          .backgroundColor(this.palette.mat)
          .onClick(() => {
            if (entry.catalogId !== null) {
              ArtVennHaptics.trigger('selection_tick');
              this.onOpenCatalog(entry.catalogId, entry.fullTitle);
            }
          })

          // Primary actions: 展阅原碑 / 关联发布
          Row({ space: 10 }) {
            if (entry.catalogId !== null) {
              Button('展阅碑帖原卷')
                .type(ButtonType.Capsule)
                .backgroundColor(this.palette.seal)
                .fontColor(this.palette.onSeal)
                .fontSize(13.5)
                .height(40)
                .layoutWeight(1)
                .onClick(() => {
                  if (entry.catalogId !== null) {
                    ArtVennHaptics.trigger('selection_tick');
                    this.onOpenCatalog(entry.catalogId, entry.fullTitle);
                  }
                })
            }

            Button('+ 关联发布')
              .type(ButtonType.Capsule)
              .backgroundColor(entry.catalogId === null ? this.palette.seal : this.palette.grouped)
              .fontColor(entry.catalogId === null ? this.palette.onSeal : this.palette.ink)
              .fontSize(13.5)
              .height(40)
              .layoutWeight(1)
              .onClick(() => {
                ArtVennHaptics.trigger('selection_tick');
                this.onPostToTimelineEntry(entry.id, entry.title);
              })
          }
          .width('100%')

          // Associated community works on this entry
          Column({ space: 8 }) {
            Divider().color(this.palette.borderRule)
            Row() {
              Text(
                timelinePostCountText(
                  this.store.deckPostsEntryId === entry.id
                    ? Math.max(this.store.deckPostsTotal, this.store.postCountFor(entry.id))
                    : this.store.postCountFor(entry.id)
                ) ?? '书友临习与考记'
              )
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(15)
                .fontColor(this.palette.ink)
                .layoutWeight(1)
              if (this.store.deckPostsLoading && this.store.deckPostsEntryId === entry.id) {
                LoadingProgress().width(14).height(14).color(this.palette.seal)
              }
            }
            .width('100%')

            if (this.store.deckPostsEntryId === entry.id && this.store.deckPostsError.length > 0) {
              Row({ space: 8 }) {
                Text(this.store.deckPostsError)
                  .fontSize(12)
                  .fontColor(this.palette.seal)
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
            } else if (this.store.deckPostsEntryId === entry.id && this.store.deckPosts.length > 0) {
              ForEach(this.store.deckPosts.slice(), (work: PublishedWorkItem) => {
                Row({ space: 10 }) {
                  Column({ space: 3 }) {
                    Text(work.title.length > 0 ? work.title : '无题作品')
                      .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                      .fontSize(14.5)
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
                .padding({ left: 12, right: 12, top: 8, bottom: 8 })
                .borderRadius(10)
                .backgroundColor(this.palette.grouped)
                .onClick(() => {
                  ArtVennHaptics.trigger('selection_tick');
                  this.onOpenWork(work.id, work.title);
                })
              }, (work: PublishedWorkItem) => `split_tl_post_${work.id}`)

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
                    this.store.loadDeckEntryPosts(entry.id, false);
                  })
              }
            } else {
              Text('轻点左侧编年词条即可切换展阅，或点「+ 关联发布」补充临习考记。')
                .fontSize(12.5)
                .lineHeight(19)
                .fontColor(this.palette.inkThird)
                .width('100%')
            }
          }
          .width('100%')
        }
        .padding(18)
        .borderRadius(HDS_CARD_RADIUS_VP)
        .backgroundColor(this.palette.raised)
        .border({ width: 0.6, color: this.palette.borderRule })
        .margin({
          left: 16,
          right: ART_VENN_ADAPTIVE.sideMarginVp,
          top: 8,
          bottom: ART_VENN_WINDOW_INSETS.floatingTabClearanceVp
        })
      }
      .edgeEffect(EdgeEffect.Spring)
      .scrollBar(BarState.Off)
      .layoutWeight(1)
      .width('100%')

      // Quick Prev / Next chronological navigation bar at bottom of right dossier leaf
      Row({ space: 10 }) {
        Button('‹ 上一条')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.grouped)
          .fontColor(this.palette.ink)
          .fontSize(12.5)
          .height(38)
          .onClick(() => {
            this.stepSplitSelectedEntry(-1);
          })

        Blank()

        Button('下一条 ›')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.grouped)
          .fontColor(this.palette.ink)
          .fontSize(12.5)
          .height(38)
          .onClick(() => {
            this.stepSplitSelectedEntry(1);
          })
      }
      .width('100%')
      .padding({
        left: 16,
        right: this.effectiveRightPadVp(),
        top: 8,
        bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 8
      })
      .border({ width: { top: 0.5 }, color: this.palette.borderRule })
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }

  build() {
    Stack({ alignContent: Alignment.TopStart }) {
      Column() {
        // Single Unified Top Bar (ArtVenn v0.3 §F.2): Leading `前219 年 ▾` (never repeating dynasty name!) + Trailing `🔍`
        Row({ space: 10 }) {
          Row({ space: 5 }) {
            Text(this.barYearTriggerText())
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(18)
              .fontColor(this.palette.ink)
              .textShadow(ArtVennFontRegistry.computeHairlineShadow(18, this.palette.ink))
            SymbolGlyph($r('sys.symbol.chevron_down'))
              .fontSize(12)
              .fontColor([this.palette.seal])
              .margin({ top: 2 })
          }
          .height(38)
          .padding({ left: 4, right: 10 })
          .alignItems(VerticalAlign.Center)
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

          HdsCircularIconButton({
            symbol: $r('sys.symbol.magnifyingglass'),
            label: '检索词条',
            isDark: this.isDark,
            highContrast: this.highContrast,
            active: this.timelineSearchOpen,
            buttonSizeVp: 36,
            iconSizeFp: 17,
            onTap: () => {
              this.timelineSearchOpen = !this.timelineSearchOpen;
              if (!this.timelineSearchOpen) {
                this.timelineSearchQuery = '';
              }
            }
          })
        }
        .width('100%')
        .padding({
          left: this.effectiveLeftPadVp(),
          right: this.effectiveRightPadVp(),
          top: ART_VENN_WINDOW_INSETS.topBarPadVp,
          bottom: 2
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
          .margin({ left: this.effectiveLeftPadVp(), right: this.effectiveRightPadVp(), bottom: 4 })
          .borderRadius(HDS_INNER_RADIUS_VP)
          .backgroundColor(this.palette.raised)
        }

        if (this.timelineSearchOpen) {
          this.TimelineSearchPane()
        } else {
          // Main chronological axis stage — splits into `左轴右卷` on unfolded md/lg foldables!
          Row({ space: 0 }) {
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
                .padding({ left: 20, right: 20, bottom: ART_VENN_WINDOW_INSETS.floatingTabClearanceVp })
                .width('100%')
                .height('100%')
                .justifyContent(FlexAlign.Center)
              } else {
                List({ scroller: this.listScroller }) {
                  ForEach(this.store.rows.slice(), (row: TimelineRow, rowIdx: number) => {
                    ListItem() {
                      if (rowIdx === 0 && row.kind === 'head') {
                        // First era heading is displayed by the pinned 26fp HeldPaper DynastyHeader directly above
                        Row().width('100%').height(42)
                      } else {
                        this.TimelineRowBuilder(row)
                      }
                    }
                  }, (row: TimelineRow, rowIdx: number) => `${rowIdx}_${row.key}_${row.groupExpanded ? '1' : '0'}`)

                  ListItem() {
                    Row().width('100%').height(ART_VENN_WINDOW_INSETS.floatingTabClearanceVp)
                  }
                }
                .width('100%')
                .height('100%')
                .cachedCount(4)
                .edgeEffect(EdgeEffect.Spring)
                .scrollBar(BarState.Off)
                .onScrollIndex((firstIndex: number) => {
                  this.store.updateVisibleRow(firstIndex);
                })
                .onScrollStop(() => {
                  this.store.updateVisibleRow(this.store.activeRowIndex, Date.now(), true);
                })

                // Pinned 26fp SongBold DynastyHeader backed by HeldPaper linear fade (zero hard rule!)
                if (this.store.rows.length > 0) {
                  Column() {
                    Row({ space: 10 }) {
                      Text(this.store.pinnedEraInfo().name)
                        .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                        .fontSize(26)
                        .fontColor(this.palette.ink)
                        .textShadow(ArtVennFontRegistry.computeHairlineShadow(26, this.palette.ink))
                      Text(
                        formatTimelineYearRange(
                          this.store.pinnedEraInfo().startYear,
                          this.store.pinnedEraInfo().endYear
                        )
                      )
                        .fontSize(12)
                        .fontColor(this.palette.inkThird)
                        .margin({ top: 6 })
                    }
                    .width('100%')
                    .padding({
                      left: this.effectiveLeftPadVp(),
                      right: Math.max(32, 26 + ART_VENN_WINDOW_INSETS.rightVp),
                      top: 2,
                      bottom: 2
                    })
                    .backgroundColor(this.palette.paper)

                    // 12vp soft HeldPaper fade (`paper -> clear`)
                    Row()
                      .width('100%')
                      .height(12)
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

                // Right-edge 22-glyph dynasty section index rail (adaptive vertical pitch + drag scrubbing)
                if (this.store.railCells.length > 0) {
                  Row() {
                    Blank()
                    Column({ space: 0 }) {
                      ForEach(this.store.railCells.slice(), (cell: TimelineRailCell) => {
                        Text(cell.glyph)
                          .fontFamily(ArtVennFontRegistry.resolveFamily('interface'))
                          .fontSize(this.railGlyphFontSizeFp())
                          .maxFontScale(1.25)
                          .fontWeight(this.isRailCellActive(cell) ? FontWeight.Bold : FontWeight.Normal)
                          .fontColor(
                            this.isRailCellActive(cell)
                              ? this.palette.seal
                              : (cell.count > 0 || cell.waits ? this.palette.inkSecond : this.palette.inkThird)
                          )
                          .width(22)
                          .layoutWeight(1)
                          .constraintSize({ maxHeight: 20 })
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
                    .padding({
                      top: 4,
                      bottom: Math.max(4, ART_VENN_WINDOW_INSETS.floatingTabClearanceVp - 4),
                      right: Math.max(2, ART_VENN_WINDOW_INSETS.rightVp)
                    })
                    .height('100%')
                    .justifyContent(FlexAlign.SpaceBetween)
                    .onAreaChange((_oldArea: Area, newArea: Area) => {
                      const h = Number(newArea.height);
                      if (Number.isFinite(h) && h > 100) {
                        this.railHeightVp = h;
                      }
                    })
                    .gesture(
                      PanGesture({ direction: PanDirection.Vertical, distance: 4 })
                        .onActionStart((e: GestureEvent) => {
                          this.lastScrubbedRailIdx = -1;
                          if (e.fingerList.length > 0) {
                            this.scrubRailAtLocalY(e.fingerList[0].localY);
                          }
                        })
                        .onActionUpdate((e: GestureEvent) => {
                          if (e.fingerList.length > 0) {
                            this.scrubRailAtLocalY(e.fingerList[0].localY);
                          }
                        })
                        .onActionEnd(() => {
                          this.lastScrubbedRailIdx = -1;
                        })
                        .onActionCancel(() => {
                          this.lastScrubbedRailIdx = -1;
                        })
                    )
                  }
                  .width('100%')
                  .height('100%')
                  .hitTestBehavior(HitTestMode.Transparent)
                }
              }
            }
            .layoutWeight(this.useSplitChronology ? 48 : 1)
            .height('100%')

            if (this.useSplitChronology && this.splitSelectedEntry !== undefined) {
              Column()
                .width(0.6)
                .height('100%')
                .backgroundColor(this.palette.borderRule)

              Column() {
                this.SplitChronologyMountedPane(this.splitSelectedEntry)
              }
              .layoutWeight(52)
              .height('100%')
            }
          }
          .width('100%')
          .layoutWeight(1)
        }
      }
      .width('100%')
      .height('100%')
      .backgroundColor(this.palette.paper)
      .bindSheet($$this.store.yearSheetOpen, this.YearSheetBuilder(), {
        detents: [SheetSize.MEDIUM, SheetSize.LARGE],
        preferType: ART_VENN_ADAPTIVE.sheetPreferType,
        enableHoverMode: true,
        hoverModeArea: HoverModeAreaType.BOTTOM_SCREEN,
        showClose: false,
        backgroundColor: this.palette.paper,
        dragBar: true,
        onDisappear: () => {
          this.store.closeYearSheet();
        }
      })

      // Mounted `装裱` card deck overlay with crisp spring scale+fade transition
      if (this.store.deckOpen) {
        Column() {
          TimelineCardDeck({
            store: this.store,
            calligraphyMode: this.calligraphyMode,
            isDark: this.isDark,
            reduceMotion: this.reduceMotion,
            qaShowcaseEnabled: this.qaShowcaseEnabled,
            resolveMediaUrl: this.resolveMediaUrl,
            onOpenCatalog: this.onOpenCatalog,
            onOpenWork: this.onOpenWork,
            onPostToTimelineEntry: this.onPostToTimelineEntry
          })
        }
        .width('100%')
        .height('100%')
        .transition(buildOverlayScaleTransition(this.reduceMotion))
      }
    }
    .width('100%')
    .height('100%')
    .onAreaChange((_oldArea: Area, newArea: Area) => {
      const w = Number(newArea.width);
      if (Number.isFinite(w) && w > 180 && Math.abs(w - this.measuredWidthVp) >= 1) {
        this.measuredWidthVp = w;
      }
    })
  }
}
