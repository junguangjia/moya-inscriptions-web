import {
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HarmonyPalette,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import {
  TimelineEraInfo,
  TimelineReignMatch,
  TimelineYearBar,
  formatTimelineYear,
  formatTimelineYearRange
} from '../model/TimelineDynastyModel';
import { TimelineStore } from '../state/TimelineStore';

/**
 * Redesigned YearSheet (HD2 / iOS 0.2 aesthetic + #526 independent dynasties):
 * - True-scale chronological density bar (`总尺`).
 * - Signed year / reign-title jump box (BCE toggle + live reign autocomplete).
 * - Clean word-cell grid of independent dynasty headings (`晚商`, `辽`, `宋`, `高丽`, `西夏`, `金`…).
 */
@ComponentV2
export struct YearSheet {
  @Param @Require store: TimelineStore;
  @Param isDark: boolean = false;
  @Param onJumped: (rowIndex: number) => void = () => {};

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  build() {
    Scroll() {
      Column({ space: 20 }) {
        // 1. True-scale 总尺 density overview
        if (this.store.yearBars.length > 0) {
          Column({ space: 6 }) {
            Row() {
              Text('历代碑帖总尺')
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(15)
                .fontColor(this.palette.ink)
                .layoutWeight(1)
              Text(`共 ${this.store.entries.length} 条目`)
                .fontSize(12)
                .fontColor(this.palette.inkThird)
            }
            .width('100%')

            Row({ space: 2 }) {
              ForEach(this.store.yearBars.slice(), (bar: TimelineYearBar) => {
                Column()
                  .layoutWeight(1)
                  .height(Math.max(4, bar.height))
                  .borderRadius(1)
                  .backgroundColor(this.palette.inkThird)
                  .opacity(0.65)
              }, (bar: TimelineYearBar) => `ybar_${bar.bucket}`)
            }
            .width('100%')
            .height(36)
            .alignItems(VerticalAlign.Bottom)
            .padding({ left: 4, right: 4, top: 4, bottom: 2 })
            .border({ width: { bottom: 0.7 }, color: this.palette.borderRule })

            Row() {
              Text('约前1250').fontSize(11).fontColor(this.palette.inkThird)
              Blank()
              Text('公元元年').fontSize(11).fontColor(this.palette.inkThird)
              Blank()
              Text('今').fontSize(11).fontColor(this.palette.inkThird)
            }
            .width('100%')
          }
          .width('100%')
        }

        // 2. Signed year / reign-title jump box
        Column({ space: 8 }) {
          Text('按纪年或年号直达')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(15)
            .fontColor(this.palette.ink)
            .width('100%')

          Row({ space: 8 }) {
            Text(this.store.yearInputBce ? '公元前' : '公元')
              .fontSize(13)
              .fontColor(this.store.yearInputBce ? this.palette.seal : this.palette.inkSecond)
              .padding({ left: 10, right: 10, top: 9, bottom: 9 })
              .borderRadius(HARMONY_RADII.filterCellVp)
              .backgroundColor(this.store.yearInputBce ? this.palette.sealWash : this.palette.slot)
              .border({
                width: 0.7,
                color: this.store.yearInputBce ? this.palette.seal : this.palette.borderRule
              })
              .onClick(() => {
                ArtVennHaptics.trigger('toggle_on');
                this.store.toggleYearBce();
              })

            TextInput({
              text: this.store.yearInputText,
              placeholder: '输入年份（如 353）或年号（如 永和）'
            })
              .layoutWeight(1)
              .height(40)
              .fontSize(14)
              .fontColor(this.palette.ink)
              .placeholderColor(this.palette.inkThird)
              .backgroundColor(this.palette.grouped)
              .borderRadius(HARMONY_RADII.filterCellVp)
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

            Button('前往')
              .type(ButtonType.Capsule)
              .backgroundColor(this.palette.seal)
              .fontColor(this.palette.onSeal)
              .fontSize(13)
              .height(40)
              .onClick(() => {
                const idx = this.store.submitYearJump();
                if (idx >= 0) {
                  ArtVennHaptics.trigger('selection_tick');
                  this.onJumped(idx);
                }
              })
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
                  .fontSize(12)
                  .fontColor(this.palette.seal)
                  .padding({ left: 10, right: 10, top: 6, bottom: 6 })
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

        // 3. Independent Dynasty Word-Cell Grid (#526)
        Column({ space: 10 }) {
          Text('诸代分目')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(15)
            .fontColor(this.palette.ink)
            .width('100%')

          Flex({ wrap: FlexWrap.Wrap }) {
            ForEach(this.store.listedEras.slice(), (info: TimelineEraInfo) => {
              Column({ space: 3 }) {
                Text(info.name)
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(16)
                  .fontColor(this.store.pinnedEra === info.era ? this.palette.seal : this.palette.ink)
                Text(formatTimelineYearRange(info.startYear, info.endYear))
                  .fontSize(11)
                  .fontColor(this.palette.inkThird)
                  .maxLines(1)
              }
              .alignItems(HorizontalAlign.Start)
              .width('31%')
              .padding({ left: 10, right: 8, top: 10, bottom: 10 })
              .margin({ right: '2%', bottom: 8 })
              .borderRadius(HARMONY_RADII.filterCellVp)
              .backgroundColor(this.store.pinnedEra === info.era ? this.palette.sealWash : this.palette.grouped)
              .border({
                width: 0.7,
                color: this.store.pinnedEra === info.era ? this.palette.seal : this.palette.borderRule
              })
              .onClick(() => {
                ArtVennHaptics.trigger('selection_tick');
                const idx = this.store.jumpToEra(info.era);
                this.onJumped(idx);
              })
            }, (info: TimelineEraInfo) => `era_cell_${info.era}`)
          }
          .width('100%')
        }
        .width('100%')
      }
      .padding({
        left: HARMONY_SPACING.sideMarginVp,
        right: HARMONY_SPACING.sideMarginVp,
        top: 8,
        bottom: 36
      })
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }
}
