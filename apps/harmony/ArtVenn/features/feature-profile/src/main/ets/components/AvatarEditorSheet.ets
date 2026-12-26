import {
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HarmonyPalette,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import { buildXuanSampleBitmap, PROFILE_TONE_OPTIONS, ProfileToneOption } from '../editors/ProfileMediaPipeline';
import { AvatarEditorStore } from '../state/AvatarEditorStore';

/**
 * Full native Avatar Editor (HM09):
 * - 1:1 circular crop reticle over interactive zoom/pan/rotate stage.
 * - Fine straighten (-45°..+45°), exposure, contrast, and 4 calligraphic tones.
 * - Exports sanitized 512px PNG with resumable background save status.
 */
@ComponentV2
export struct AvatarEditorSheet {
  @Param @Require store: AvatarEditorStore;
  @Param isDark: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param onPickPhoto: () => void = () => {};
  @Param onSaved: () => void = () => {};

  private pinchStartZoom: number = 1.0;

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  build() {
    Scroll() {
      Column({ space: 18 }) {
        // 1:1 Circular Crop Preview Stage on Mat Ground
        Stack({ alignContent: Alignment.Center }) {
          if (this.store.sourceUri.length > 0 && !this.store.sourceUri.startsWith('memory://')) {
            Image(this.store.sourceUri)
              .width(240)
              .height(240)
              .objectFit(ImageFit.Cover)
              .scale({ x: this.store.zoom, y: this.store.zoom })
              .rotate({ angle: this.store.rotationQuarterTurns * 90 + this.store.fineAngleDeg })
              .translate({ x: this.store.panX * 80, y: this.store.panY * 80 })
              .borderRadius(120)
          } else {
            Column({ space: 6 }) {
              Text('由于艺 · 印像')
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(20)
                .fontColor(this.palette.inkSecond)
              Text(`${this.store.zoom.toFixed(1)}× · ${this.store.rotationQuarterTurns * 90 + Math.round(this.store.fineAngleDeg)}°`)
                .fontSize(12)
                .fontColor(this.palette.inkThird)
            }
            .width(240)
            .height(240)
            .justifyContent(FlexAlign.Center)
            .backgroundColor(this.palette.grouped)
            .borderRadius(120)
          }

          // Crisp 1:1 circular crop reticle ring
          Row()
            .width(240)
            .height(240)
            .borderRadius(120)
            .border({ width: 1.4, color: this.palette.seal })
            .hitTestBehavior(HitTestMode.None)
        }
        .width('100%')
        .height(268)
        .backgroundColor(this.palette.mat)
        .gesture(
          PinchGesture()
            .onActionStart(() => {
              this.pinchStartZoom = this.store.zoom;
            })
            .onActionUpdate((e: GestureEvent) => {
              this.store.setZoom(this.pinchStartZoom * e.scale);
            })
        )

        // Photo Picker & Quick Transform Actions
        Row({ space: 10 }) {
          Button('选择相册照片')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.slot)
            .fontColor(this.palette.ink)
            .height(38)
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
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
                this.store.selectSourceBitmap(buildXuanSampleBitmap(512, 512));
              })
          }

          Button('旋转 90°')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.slot)
            .fontColor(this.palette.ink)
            .height(38)
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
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

        // Zoom, Fine Straighten, Exposure, Contrast Sliders
        Column({ space: 12 }) {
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
            Text('拉直').fontSize(13).fontColor(this.palette.inkSecond).width(44)
            Slider({ value: this.store.fineAngleDeg, min: -45, max: 45, step: 1 })
              .selectedColor(this.palette.seal)
              .layoutWeight(1)
              .onChange((val: number) => {
                this.store.fineAngleDeg = Math.round(val);
              })
            Text(`${Math.round(this.store.fineAngleDeg)}°`).fontSize(12).fontColor(this.palette.inkThird).width(42).textAlign(TextAlign.End)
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

          Row() {
            Text('对比').fontSize(13).fontColor(this.palette.inkSecond).width(44)
            Slider({ value: this.store.contrast, min: -1.0, max: 1.0, step: 0.05 })
              .selectedColor(this.palette.seal)
              .layoutWeight(1)
              .onChange((val: number) => {
                this.store.contrast = Math.round(val * 100) / 100;
              })
            Text(`${Math.round(this.store.contrast * 100)}`).fontSize(12).fontColor(this.palette.inkThird).width(42).textAlign(TextAlign.End)
          }
          .width('100%')
        }
        .width('100%')

        // Calligraphic Tone Presets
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
                ArtVennHaptics.trigger('selection_tick');
                this.store.tonePreset = opt.id;
              })
          }, (opt: ProfileToneOption) => `av_tone_${opt.id}`)
        }
        .width('100%')

        if (this.store.errorMessage.length > 0) {
          Text(this.store.errorMessage).fontSize(13).fontColor(this.palette.seal).width('100%')
        } else if (this.store.statusCopy.length > 0) {
          Text(this.store.statusCopy).fontSize(13).fontColor(this.palette.inkSecond).width('100%')
        }

        Button(
          this.store.savePhase === 'waiting_network'
            ? '继续保存头像'
            : this.store.savePhase === 'uploading' || this.store.savePhase === 'applying'
              ? '正在保存…'
              : '导出 512px 洁净头像并保存'
        )
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.seal)
          .fontColor(this.palette.onSeal)
          .width('100%')
          .height(46)
          .onClick(async () => {
            const ok = this.store.hasPendingResumableSave()
              ? await this.store.resumePendingSave()
              : await this.store.saveAvatar();
            if (ok) {
              ArtVennHaptics.trigger('success');
              this.onSaved();
            }
          })
      }
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 10, bottom: 36 })
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }
}
