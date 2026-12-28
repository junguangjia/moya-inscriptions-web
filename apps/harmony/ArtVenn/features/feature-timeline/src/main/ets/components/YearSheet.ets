import {
  ART_VENN_ADAPTIVE,
  ART_VENN_WINDOW_INSETS,
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HarmonyPalette,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import { TimelineEntry } from '@artvenn/core-model';
import {
  TIMELINE_ERAS,
  TIMELINE_NOW_YEAR,
  TimelineEra,
  TimelineEraInfo,
  TimelineReignMatch,
  formatTimelineYear,
  formatTimelineYearRange,
  rowIndexForYear
} from '../model/TimelineDynastyModel';
import { TimelineStore } from '../state/TimelineStore';

const HISTOGRAM_START_YEAR: number = -1250;
const HISTOGRAM_SLOT_COUNT: number = 64;

interface HistogramSlot {
  readonly slotIndex: number;
  readonly startYear: number;
  readonly count: number;
  readonly baseHeightVp: number;
}

/**
 * Redesigned `纪年` Sheet (`YearSheet` — Section F.3 / ArtVenn v0.3 + #526 independent dynasties):
 * - Top bar: `✕`, `"纪年"`, trailing seal-red `前往`.
 * - Header: `44fp` Song monospaced year + `"年"` on left; right-aligned `17fp` Song `YearNames`
 *   listing ALL coexisting regimes of that year at equal weight joined by `" · "` (e.g. `1082` ->
 *   `辽 · 宋 · 高丽 · 西夏`), plus nearest entry title below.
 * - `118vp`-tall Quarter-Century Density Histogram with Gaussian wave lift around a `1.5vp`
 *   seal-red vertical needle (`5×5vp` top knob) and `0.2×` downward fine-scrubbing.
 * - Capsule year / reign search (`"年份或年号"`).
 * - 4-Column Chronological Dynasty Grid highlighting all coexisting regimes simultaneously.
 */
@ComponentV2
export struct YearSheet {
  @Param @Require store: TimelineStore;
  @Param isDark: boolean = false;
  @Param onJumped: (rowIndex: number) => void = () => {};

  @Local private scrubYear: number = 353;
  @Local private isScrubbing: boolean = false;
  @Local private rulerWidthVp: number = 340;
  private exactScrubYear: number = 353;
  private lastScrubOffsetX: number = 0;
  private lastRegimeKey: string = '';
  private initializedYear: boolean = false;

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  aboutToAppear(): void {
    if (!this.initializedYear) {
      this.initializedYear = true;
      const activeRow = this.store.rows[this.store.activeRowIndex];
      if (activeRow !== undefined && activeRow.year !== null) {
        this.scrubYear = activeRow.year === 0 ? 1 : activeRow.year;
      } else {
        const eraInfo = this.store.pinnedEraInfo();
        this.scrubYear = eraInfo.startYear === 0 ? 1 : eraInfo.startYear;
      }
      this.lastRegimeKey = this.coexistingRegimesText;
    }
  }

  @Computed
  get coexistingEras(): TimelineEraInfo[] {
    const y = this.scrubYear;
    const matches: TimelineEraInfo[] = [];
    for (let i = 0; i < TIMELINE_ERAS.length; i++) {
      const info = TIMELINE_ERAS[i];
      if (info.rest) {
        continue;
      }
      const end = info.endYear === null ? TIMELINE_NOW_YEAR : info.endYear;
      if (info.startYear <= y && y <= end) {
        matches.push(info);
      }
    }
    return matches;
  }

  @Computed
  get coexistingRegimesText(): string {
    const eras = this.coexistingEras;
    if (eras.length === 0) {
      return this.store.pinnedEraInfo().name;
    }
    const names: string[] = [];
    for (let i = 0; i < eras.length; i++) {
      if (names.indexOf(eras[i].name) < 0) {
        names.push(eras[i].name);
      }
    }
    return names.join(' · ');
  }

  @Computed
  get nearestEntryTitle(): string {
    if (this.store.entries.length === 0) {
      return '';
    }
    let best: TimelineEntry | undefined = undefined;
    let bestDist = Number.POSITIVE_INFINITY;
    for (let i = 0; i < this.store.entries.length; i++) {
      const e = this.store.entries[i];
      if (!e.onAxis) {
        continue;
      }
      const dist = Math.abs(e.startYear - this.scrubYear);
      if (dist < bestDist) {
        bestDist = dist;
        best = e;
      }
    }
    return best !== undefined ? `${best.title}（${formatTimelineYear(best.startYear)}）` : '';
  }

  @Computed
  get histogramSlots(): HistogramSlot[] {
    const totalSpan = Math.max(1, TIMELINE_NOW_YEAR - HISTOGRAM_START_YEAR);
    const step = totalSpan / HISTOGRAM_SLOT_COUNT;
    const counts: number[] = [];
    for (let s = 0; s < HISTOGRAM_SLOT_COUNT; s++) {
      counts.push(0);
    }
    let maxCount = 1;
    for (let i = 0; i < this.store.entries.length; i++) {
      const e = this.store.entries[i];
      if (!e.onAxis) {
        continue;
      }
      const idx = Math.max(0, Math.min(HISTOGRAM_SLOT_COUNT - 1, Math.floor((e.startYear - HISTOGRAM_START_YEAR) / step)));
      counts[idx] += 1;
      if (counts[idx] > maxCount) {
        maxCount = counts[idx];
      }
    }
    const slots: HistogramSlot[] = [];
    for (let s = 0; s < HISTOGRAM_SLOT_COUNT; s++) {
      const norm = Math.pow(counts[s] / maxCount, 0.55);
      slots.push({
        slotIndex: s,
        startYear: Math.round(HISTOGRAM_START_YEAR + s * step),
        count: counts[s],
        baseHeightVp: counts[s] === 0 ? 6 : Math.round(12 + norm * 72)
      });
    }
    return slots;
  }

  private needleFraction(): number {
    const span = Math.max(1, TIMELINE_NOW_YEAR - HISTOGRAM_START_YEAR);
    return Math.max(0, Math.min(1, (this.scrubYear - HISTOGRAM_START_YEAR) / span));
  }

  private slotHeightWithGaussianWave(slot: HistogramSlot): number {
    const slotFrac = (slot.slotIndex + 0.5) / HISTOGRAM_SLOT_COUNT;
    const distPx = (slotFrac - this.needleFraction()) * this.rulerWidthVp;
    const wave = Math.exp(-Math.pow(distPx / 18, 2));
    return Math.min(102, Math.round(slot.baseHeightVp + wave * (this.isScrubbing ? 20 : 10)));
  }

  private isEraCoexisting(era: TimelineEra): boolean {
    const list = this.coexistingEras;
    if (list.length === 0) {
      return this.store.pinnedEra === era;
    }
    for (let i = 0; i < list.length; i++) {
      if (list[i].era === era) {
        return true;
      }
    }
    return false;
  }

  private setScrubYearWithHaptic(rawYear: number): void {
    let clamped = Math.max(HISTOGRAM_START_YEAR, Math.min(TIMELINE_NOW_YEAR, Math.round(rawYear)));
    if (clamped === 0) {
      clamped = rawYear >= 0 ? 1 : -1;
    }
    if (clamped !== this.scrubYear) {
      this.scrubYear = clamped;
      const nextKey = this.coexistingRegimesText;
      if (nextKey !== this.lastRegimeKey) {
        this.lastRegimeKey = nextKey;
        ArtVennHaptics.trigger('selection_tick');
      }
    }
  }

  private jumpToCurrentScrubYear(): void {
    ArtVennHaptics.trigger('selection_tick');
    if (this.store.yearInputText.trim().length > 0) {
      const idx = this.store.submitYearJump();
      if (idx >= 0) {
        this.onJumped(idx);
        return;
      }
    }
    const target = rowIndexForYear(this.store.rows, this.scrubYear);
    this.store.closeYearSheet();
    const jumped = this.store.jumpToRowIndex(target);
    this.onJumped(jumped);
  }

  private eraGridColumnCount(): number {
    return this.rulerWidthVp >= 460 ? 5 : 4;
  }

  private eraGridRows(): TimelineEraInfo[][] {
    const cols = this.eraGridColumnCount();
    const all = this.store.listedEras;
    const rows: TimelineEraInfo[][] = [];
    for (let i = 0; i < all.length; i += cols) {
      rows.push(all.slice(i, i + cols));
    }
    return rows;
  }

  private eraRowSpacerIndices(rowLength: number): number[] {
    const missing = Math.max(0, this.eraGridColumnCount() - rowLength);
    const out: number[] = [];
    for (let i = 0; i < missing; i++) {
      out.push(i);
    }
    return out;
  }

  build() {
    Column() {
      // Top Bar: ✕ · 纪年 · 前往
      Row() {
        Row() {
          SymbolGlyph($r('sys.symbol.xmark'))
            .fontSize(17)
            .fontColor([this.palette.ink])
        }
        .width(44)
        .height(44)
        .borderRadius(22)
        .backgroundColor(this.palette.grouped)
        .justifyContent(FlexAlign.Center)
        .onClick(() => {
          this.store.closeYearSheet();
        })

        Text('纪年')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(18)
          .fontColor(this.palette.ink)
          .layoutWeight(1)
          .textAlign(TextAlign.Center)

        Button('前往')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.seal)
          .fontColor(this.palette.onSeal)
          .fontSize(14)
          .fontWeight(FontWeight.Medium)
          .height(38)
          .onClick(() => {
            this.jumpToCurrentScrubYear();
          })
      }
      .width('100%')
      .padding({
        left: ART_VENN_ADAPTIVE.sideMarginVp,
        right: ART_VENN_ADAPTIVE.sideMarginVp,
        top: 12,
        bottom: 8
      })

      Scroll() {
        Column({ space: 18 }) {
          // 1. 44fp Year + Equal-Weight Coexisting Regimes + Interactive Quarter-Century Density Histogram
          Column({ space: 8 }) {
            Row({ space: 12 }) {
              Row({ space: 4 }) {
                Text(formatTimelineYear(this.scrubYear))
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(42)
                  .fontColor(this.palette.ink)
                Text('年')
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(17)
                  .fontColor(this.palette.inkSecond)
                  .margin({ top: 14 })
              }
              .alignItems(VerticalAlign.Center)

              Column({ space: 4 }) {
                Text(this.coexistingRegimesText)
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(17)
                  .fontColor(this.palette.ink)
                  .textAlign(TextAlign.End)
                  .maxLines(2)
                  .textOverflow({ overflow: TextOverflow.Ellipsis })
                  .width('100%')

                if (this.nearestEntryTitle.length > 0) {
                  Text(this.nearestEntryTitle)
                    .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                    .fontSize(13)
                    .fontColor(this.palette.inkSecond)
                    .textAlign(TextAlign.End)
                    .maxLines(1)
                    .textOverflow({ overflow: TextOverflow.Ellipsis })
                    .width('100%')
                }
              }
              .layoutWeight(1)
              .alignItems(HorizontalAlign.End)
            }
            .width('100%')
            .alignItems(VerticalAlign.Bottom)

            // 118vp Interactive Histogram with 1.5vp Seal-Red Needle & Swelling Knob
            Stack({ alignContent: Alignment.BottomStart }) {
              Row({ space: 2 }) {
                ForEach(this.histogramSlots, (slot: HistogramSlot) => {
                  Column()
                    .layoutWeight(1)
                    .height(this.slotHeightWithGaussianWave(slot))
                    .borderRadius(1)
                    .backgroundColor(slot.count > 0 ? this.palette.inkSecond : this.palette.borderRule)
                    .opacity(slot.count > 0 ? 0.72 : 0.35)
                }, (slot: HistogramSlot) => `hist_${slot.slotIndex}`)
              }
              .width('100%')
              .height(106)
              .alignItems(VerticalAlign.Bottom)
              .padding({ bottom: 2 })
              .border({ width: { bottom: 0.8 }, color: this.palette.borderRule })

              // 1.5vp Seal-Red Vertical Needle + Top Swelling Knob
              Column() {
                Column()
                  .width(this.isScrubbing ? 10 : 7.5)
                  .height(this.isScrubbing ? 10 : 7.5)
                  .borderRadius(5)
                  .backgroundColor(this.palette.seal)
                Column()
                  .width(1.5)
                  .height(104)
                  .backgroundColor(this.palette.seal)
              }
              .alignItems(HorizontalAlign.Center)
              .offset({
                x: Math.max(0, Math.min(this.rulerWidthVp - 10, this.needleFraction() * this.rulerWidthVp - 5)),
                y: 0
              })
            }
            .width('100%')
            .height(118)
            .onAreaChange((_oldArea: Area, newArea: Area) => {
              const w = Number(newArea.width);
              if (w > 120) {
                this.rulerWidthVp = w;
              }
            })
            .onClick((event: ClickEvent) => {
              const frac = Math.max(0, Math.min(1, event.x / Math.max(1, this.rulerWidthVp)));
              const targetY = HISTOGRAM_START_YEAR + frac * (TIMELINE_NOW_YEAR - HISTOGRAM_START_YEAR);
              if (this.store.yearInputText.length > 0) {
                this.store.updateYearInput('');
              }
              this.setScrubYearWithHaptic(targetY);
            })
            .gesture(
              PanGesture({ direction: PanDirection.Horizontal, distance: 4 })
                .onActionStart(() => {
                  this.isScrubbing = true;
                  this.exactScrubYear = this.scrubYear;
                  this.lastScrubOffsetX = 0;
                  if (this.store.yearInputText.length > 0) {
                    this.store.updateYearInput('');
                  }
                })
                .onActionUpdate((event: GestureEvent) => {
                  const localY = event.fingerList.length > 0 ? event.fingerList[0].localY : 60;
                  // Moving finger downward (`localY > 130`) engages continuous incremental 0.2x fine-scrubbing!
                  const gain = localY > 130 ? 0.2 : 1.0;
                  const deltaX = event.offsetX - this.lastScrubOffsetX;
                  this.lastScrubOffsetX = event.offsetX;
                  const yearsPerVp = (TIMELINE_NOW_YEAR - HISTOGRAM_START_YEAR) / Math.max(120, this.rulerWidthVp);
                  this.exactScrubYear = Math.max(
                    HISTOGRAM_START_YEAR,
                    Math.min(TIMELINE_NOW_YEAR, this.exactScrubYear + deltaX * yearsPerVp * gain)
                  );
                  this.setScrubYearWithHaptic(this.exactScrubYear);
                })
                .onActionEnd(() => {
                  this.isScrubbing = false;
                  this.lastScrubOffsetX = 0;
                })
                .onActionCancel(() => {
                  this.isScrubbing = false;
                  this.lastScrubOffsetX = 0;
                })
            )

            Row() {
              Text('约前1250').fontSize(11).fontColor(this.palette.inkThird)
              Blank()
              Text(this.isScrubbing ? '下滑手指可精细微调（0.2×）' : '左右滑动标尺检视同世政权')
                .fontSize(11)
                .fontColor(this.isScrubbing ? this.palette.seal : this.palette.inkThird)
              Blank()
              Text('今').fontSize(11).fontColor(this.palette.inkThird)
            }
            .width('100%')
          }
          .width('100%')

          // 2. Capsule Year / Reign Search (`年份或年号`)
          Column({ space: 8 }) {
            Row({ space: 8 }) {
              Text(this.store.yearInputBce ? '公元前' : '公元')
                .fontSize(13)
                .fontWeight(FontWeight.Medium)
                .fontColor(this.store.yearInputBce ? this.palette.seal : this.palette.inkSecond)
                .padding({ left: 12, right: 12, top: 9, bottom: 9 })
                .borderRadius(HARMONY_RADII.capsuleVp)
                .backgroundColor(this.store.yearInputBce ? this.palette.sealWash : this.palette.grouped)
                .onClick(() => {
                  ArtVennHaptics.trigger('toggle_on');
                  this.store.toggleYearBce();
                })

              Row({ space: 6 }) {
                SymbolGlyph($r('sys.symbol.magnifyingglass'))
                  .fontSize(15)
                  .fontColor([this.palette.inkThird])
                TextInput({
                  text: this.store.yearInputText,
                  placeholder: '年份或年号（如 632、前219、永和）'
                })
                  .layoutWeight(1)
                  .height(40)
                  .fontSize(14)
                  .fontColor(this.palette.ink)
                  .placeholderColor(this.palette.inkThird)
                  .caretColor(this.palette.seal)
                  .backgroundColor(Color.Transparent)
                  .enterKeyType(EnterKeyType.Go)
                  .onChange((val: string) => {
                    this.store.updateYearInput(val);
                  })
                  .onSubmit(() => {
                    const idx = this.store.submitYearJump();
                    if (idx >= 0) {
                      ArtVennHaptics.trigger('selection_tick');
                      this.onJumped(idx);
                    }
                  })
              }
              .layoutWeight(1)
              .padding({ left: 12, right: 12 })
              .borderRadius(HARMONY_RADII.inputFieldVp)
              .backgroundColor(this.palette.grouped)
            }
            .width('100%')

            if (this.store.yearJumpError.length > 0) {
              Text(this.store.yearJumpError)
                .fontSize(12)
                .fontColor(this.palette.seal)
                .width('100%')
            }

            if (this.store.reignMatches.length > 0) {
              Flex({ wrap: FlexWrap.Wrap }) {
                ForEach(this.store.reignMatches.slice(), (m: TimelineReignMatch) => {
                  Text(`${m.dateLabel} · ${formatTimelineYear(m.year)}`)
                    .fontSize(13)
                    .fontColor(this.palette.seal)
                    .padding({ left: 12, right: 12, top: 7, bottom: 7 })
                    .margin({ right: 8, bottom: 6 })
                    .borderRadius(HARMONY_RADII.filterCellVp)
                    .backgroundColor(this.palette.sealWash)
                    .onClick(() => {
                      ArtVennHaptics.trigger('selection_tick');
                      const idx = this.store.jumpToReign(m);
                      this.onJumped(idx);
                    })
                }, (m: TimelineReignMatch) => `rm_${m.era}_${m.year}_${m.dateLabel}`)
              }
              .width('100%')
            }
          }
          .width('100%')

          // 3. 4-Column Chronological Independent Dynasty Grid (coexisting regimes highlight together!)
          Column({ space: 10 }) {
            Text('诸代分目')
              .fontSize(13)
              .fontWeight(FontWeight.Medium)
              .fontColor(this.palette.inkSecond)
              .width('100%')

            Column({ space: 8 }) {
              ForEach(this.eraGridRows(), (eraRow: TimelineEraInfo[], rowIdx: number) => {
                Row({ space: 6 }) {
                  ForEach(eraRow, (info: TimelineEraInfo) => {
                    Column({ space: 3 }) {
                      Text(info.name)
                        .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                        .fontSize(16)
                        .fontColor(this.isEraCoexisting(info.era) ? this.palette.seal : this.palette.ink)
                        .maxLines(1)
                        .textOverflow({ overflow: TextOverflow.Ellipsis })
                      Text(formatTimelineYearRange(info.startYear, info.endYear))
                        .fontSize(10)
                        .fontColor(this.palette.inkThird)
                        .maxLines(1)
                        .textOverflow({ overflow: TextOverflow.Ellipsis })
                    }
                    .alignItems(HorizontalAlign.Start)
                    .layoutWeight(1)
                    .constraintSize({ minHeight: 48 })
                    .padding({ left: 8, right: 6, top: 8, bottom: 8 })
                    .borderRadius(HARMONY_RADII.filterCellVp)
                    .backgroundColor(this.isEraCoexisting(info.era) ? this.palette.raised : this.palette.grouped)
                    .border({
                      width: this.isEraCoexisting(info.era) ? 1 : 0,
                      color: this.palette.seal
                    })
                    .onClick(() => {
                      ArtVennHaptics.trigger('selection_tick');
                      const idx = this.store.jumpToEra(info.era);
                      this.onJumped(idx);
                    })
                  }, (info: TimelineEraInfo) => `era_cell_${info.era}`)

                  ForEach(this.eraRowSpacerIndices(eraRow.length), (sp: number) => {
                    Blank().layoutWeight(1)
                  }, (sp: number) => `era_sp_${rowIdx}_${sp}`)
                }
                .width('100%')
              }, (eraRow: TimelineEraInfo[], rowIdx: number) => `era_row_${this.eraGridColumnCount()}_${rowIdx}_${eraRow.length > 0 ? eraRow[0].era : ''}`)
            }
            .width('100%')
          }
          .width('100%')
        }
        .padding({
          left: ART_VENN_ADAPTIVE.sideMarginVp,
          right: ART_VENN_ADAPTIVE.sideMarginVp,
          top: 4,
          bottom: Math.max(36, ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 24)
        })
      }
      .edgeEffect(EdgeEffect.Spring)
      .layoutWeight(1)
      .width('100%')
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }
}
