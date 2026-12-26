import {
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HarmonyPalette,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import { buildXuanSampleBitmap, PROFILE_TONE_OPTIONS, ProfileToneOption } from '../editors/ProfileMediaPipeline';
import { CoverEditorStore } from '../state/CoverEditorStore';

/**
 * Full Profile Cover Editor (HM09):
 * - 4:3 framing stage with zoom, pan, rotate, straighten, light/contrast & tones.
 * - Live dual viewport toggle (`手机预览` / `电脑预览`) + toggleable safe-area `参考线`.
 * - 4-step receipt progress + stepped PNG export + explicit `移除背景`.
 */
@ComponentV2
export struct CoverEditorSheet {
  @Param @Require store: CoverEditorStore;
  @Param isDark: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param onPickPhoto: () => void = () => {};
  @Param onSaved: () => void = () => {};

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  build() {
    Scroll() {
      Column({ space: 16 }) {
        // Dual Viewport Mode Bar + Safe-Area Guide Toggle
        Row({ space: 10 }) {
          Text('手机预览')
            .fontSize(13)
            .fontColor(this.store.previewViewport === 'phone' ? this.palette.seal : this.palette.inkSecond)
            .padding({ left: 12, right: 12, top: 6, bottom: 6 })
            .borderRadius(HARMONY_RADII.capsuleVp)
            .backgroundColor(this.store.previewViewport === 'phone' ? this.palette.sealWash : this.palette.slot)
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.store.previewViewport = 'phone';
            })

          Text('电脑预览')
            .fontSize(13)
            .fontColor(this.store.previewViewport === 'desktop' ? this.palette.seal : this.palette.inkSecond)
            .padding({ left: 12, right: 12, top: 6, bottom: 6 })
            .borderRadius(HARMONY_RADII.capsuleVp)
            .backgroundColor(this.store.previewViewport === 'desktop' ? this.palette.sealWash : this.palette.slot)
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.store.previewViewport = 'desktop';
            })

          Blank()

          Text(this.store.showGuides ? '参考线：开' : '参考线：关')
            .fontSize(12)
            .fontColor(this.store.showGuides ? this.palette.seal : this.palette.inkThird)
            .padding({ left: 10, right: 10, top: 6, bottom: 6 })
            .borderRadius(HARMONY_RADII.filterCellVp)
            .backgroundColor(this.palette.grouped)
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.store.toggleGuides();
            })
        }
        .width('100%')

        // 4:3 Framing Stage with Live Phone/Desktop Safe-Area Overlay
        Stack({ alignContent: Alignment.BottomStart }) {
          if (this.store.sourceUri.length > 0 && !this.store.sourceUri.startsWith('memory://')) {
            Image(this.store.sourceUri)
              .width('100%')
              .height('100%')
              .objectFit(ImageFit.Cover)
              .scale({ x: this.store.zoom, y: this.store.zoom })
              .rotate({ angle: this.store.rotationQuarterTurns * 90 + this.store.fineAngleDeg })
              .translate({ x: this.store.panX * 90, y: this.store.panY * 68 })
          } else {
            Column({ space: 6 }) {
              Text('4 : 3 封面构图画布')
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(18)
                .fontColor(this.palette.inkSecond)
              Text(this.store.previewViewport === 'phone' ? '手机端全屏封面裁切预览' : '桌面端宽幅封面裁切预览')
                .fontSize(12)
                .fontColor(this.palette.inkThird)
            }
            .width('100%')
            .height('100%')
            .justifyContent(FlexAlign.Center)
            .backgroundColor(this.palette.mat)
          }

          if (this.store.showGuides) {
            // Lower-left identity safe-area guide matching Two-Screen Profile layout
            Column({ space: 4 }) {
              Row({ space: 8 }) {
                Row().width(28).height(28).borderRadius(14).backgroundColor(this.palette.paper).opacity(0.75)
                Column({ space: 3 }) {
                  Row().width(76).height(8).borderRadius(4).backgroundColor(this.palette.paper).opacity(0.75)
                  Row().width(52).height(6).borderRadius(3).backgroundColor(this.palette.paper).opacity(0.55)
                }
                .alignItems(HorizontalAlign.Start)
              }
              Text('左下角身份信息避让区')
                .fontSize(10)
                .fontColor(this.palette.inkThird)
            }
            .padding(10)
            .margin({ left: 12, bottom: 12 })
            .border({ width: 0.8, color: this.palette.seal, style: BorderStyle.Dashed })
          }
        }
        .width('100%')
        .height(this.store.previewViewport === 'phone' ? 240 : 185)
        .clip(true)
        .border({ width: 0.8, color: this.palette.borderRule })

        // Picker & Transform Controls
        Row({ space: 10 }) {
          Button('选择背景照片')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.slot)
            .fontColor(this.palette.ink)
            .height(38)
            .onClick(() => {
              this.onPickPhoto();
            })

          if (this.qaShowcaseEnabled) {
            Button('模拟样图')
              .type(ButtonType.Capsule)
              .backgroundColor(this.palette.sealWash)
              .fontColor(this.palette.seal)
              .height(38)
              .onClick(() => {
                ArtVennHaptics.trigger('selection_tick');
                this.store.selectSourceBitmap(buildXuanSampleBitmap(960, 720));
              })
          }

          Button('旋转 90°')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.slot)
            .fontColor(this.palette.ink)
            .height(38)
            .onClick(() => {
              this.store.rotate90();
            })

          Button('复原')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.slot)
            .fontColor(this.palette.inkSecond)
            .height(38)
            .onClick(() => {
              this.store.resetAdjustments();
            })
        }
        .width('100%')

        // Sliders
        Column({ space: 10 }) {
          Row() {
            Text('缩放').fontSize(13).fontColor(this.palette.inkSecond).width(44)
            Slider({ value: this.store.zoom, min: 1.0, max: 4.0, step: 0.05 })
              .selectedColor(this.palette.seal)
              .layoutWeight(1)
              .onChange((val: number) => {
                this.store.setZoom(val);
              })
            Text(`${this.store.zoom.toFixed(1)}×`).fontSize(12).fontColor(this.palette.inkThird).width(42).textAlign(TextAlign.End)
          }
          .width('100%')

          Row() {
            Text('水平').fontSize(13).fontColor(this.palette.inkSecond).width(44)
            Slider({ value: this.store.panX, min: -1.0, max: 1.0, step: 0.05 })
              .selectedColor(this.palette.seal)
              .layoutWeight(1)
              .onChange((val: number) => {
                this.store.setPan(val, this.store.panY);
              })
            Text(`${Math.round(this.store.panX * 100)}`).fontSize(12).fontColor(this.palette.inkThird).width(42).textAlign(TextAlign.End)
          }
          .width('100%')

          Row() {
            Text('垂直').fontSize(13).fontColor(this.palette.inkSecond).width(44)
            Slider({ value: this.store.panY, min: -1.0, max: 1.0, step: 0.05 })
              .selectedColor(this.palette.seal)
              .layoutWeight(1)
              .onChange((val: number) => {
                this.store.setPan(this.store.panX, val);
              })
            Text(`${Math.round(this.store.panY * 100)}`).fontSize(12).fontColor(this.palette.inkThird).width(42).textAlign(TextAlign.End)
          }
          .width('100%')

          Row() {
            Text('明暗').fontSize(13).fontColor(this.palette.inkSecond).width(44)
            Slider({ value: this.store.exposure, min: -1.0, max: 1.0, step: 0.05 })
              .selectedColor(this.palette.seal)
              .layoutWeight(1)
              .onChange((val: number) => {
                this.store.exposure = Math.round(val * 100) / 100;
              })
            Text(`${Math.round(this.store.exposure * 100)}`).fontSize(12).fontColor(this.palette.inkThird).width(42).textAlign(TextAlign.End)
          }
          .width('100%')
        }
        .width('100%')

        // Tones
        Row({ space: 10 }) {
          ForEach(PROFILE_TONE_OPTIONS, (opt: ProfileToneOption) => {
            Text(opt.label)
              .fontSize(13)
              .fontColor(this.store.tonePreset === opt.id ? this.palette.seal : this.palette.inkSecond)
              .padding({ left: 12, right: 12, top: 7, bottom: 7 })
              .borderRadius(HARMONY_RADII.filterCellVp)
              .backgroundColor(this.store.tonePreset === opt.id ? this.palette.sealWash : this.palette.grouped)
              .border({
                width: 0.7,
                color: this.store.tonePreset === opt.id ? this.palette.seal : this.palette.borderRule
              })
              .onClick(() => {
                this.store.tonePreset = opt.id;
              })
          }, (opt: ProfileToneOption) => `cv_tone_${opt.id}`)
        }
        .width('100%')

        // 4-step receipt indicator
        if (this.store.receiptStep > 0 || this.store.receiptLabel.length > 0) {
          Column({ space: 6 }) {
            Progress({ value: this.store.receiptStep, total: 4, type: ProgressType.Linear })
              .color(this.palette.seal)
              .width('100%')
            Text(this.store.receiptLabel).fontSize(12).fontColor(this.palette.inkSecond).width('100%')
          }
          .width('100%')
        }

        if (this.store.fallbackDisplayNotice.length > 0) {
          Text(this.store.fallbackDisplayNotice).fontSize(12).fontColor(this.palette.inkSecond).width('100%')
        }
        if (this.store.errorMessage.length > 0) {
          Text(this.store.errorMessage).fontSize(13).fontColor(this.palette.seal).width('100%')
        }

        Row({ space: 12 }) {
          Button('移除背景')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.slot)
            .fontColor(this.palette.inkSecond)
            .height(44)
            .enabled(!this.store.saving)
            .onClick(async () => {
              const ok = await this.store.removeCover();
              if (ok) {
                this.onSaved();
              }
            })

          Button(this.store.saving ? '正在保存…' : '保存主页背景')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .height(44)
            .layoutWeight(1)
            .enabled(!this.store.saving)
            .onClick(async () => {
              const ok = await this.store.saveCover();
              if (ok) {
                ArtVennHaptics.trigger('success');
                this.onSaved();
              }
            })
        }
        .width('100%')
      }
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 10, bottom: 36 })
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }
}
