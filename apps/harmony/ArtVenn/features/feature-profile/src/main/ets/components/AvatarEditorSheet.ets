import {
  ART_VENN_ADAPTIVE,
  ART_VENN_WINDOW_INSETS,
  ArtVennFontRegistry,
  ArtVennHaptics,
  ArtVennWoodenPlaque,
  HARMONY_RADII,
  HARMONY_SPACING,
  HarmonyPalette,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import { buildXuanSampleBitmap, PROFILE_TONE_OPTIONS, ProfileToneOption } from '../editors/ProfileMediaPipeline';
import { AvatarEditorStore } from '../state/AvatarEditorStore';

/**
 * Full native Avatar Cropper (`AvatarCropper` — Section G.2 / HM09):
 * - 1:1 circular crop reticle over interactive 1-finger pan + 2-finger pinch stage on `Color.mat`.
 * - Live Multi-Size `AvatarFoot` Preview (`72vp` profile + nickname/`斋号` wooden plaque,
 *   `36vp` colophon/feed avatar, and `22vp` inline avatar) updating in real time while framing!
 * - Fine straighten (`-45°..+45°`), exposure, contrast, and 4 calligraphic paper/ink tones.
 * - Exports sanitized `512px` PNG with resumable background save status.
 */
@ComponentV2
export struct AvatarEditorSheet {
  @Param @Require store: AvatarEditorStore;
  @Param previewDisplayName: string = '书友';
  @Param previewStudioName: string = '清远斋';
  @Param isDark: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param onPickPhoto: () => void = () => {};
  @Param onSaved: () => void = () => {};

  @Local private measuredWidthVp: number = 0;
  private pinchStartZoom: number = 1.0;
  private panStartX: number = 0;
  private panStartY: number = 0;

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Computed
  get useSideBySideCropper(): boolean {
    return !ART_VENN_ADAPTIVE.isHoverMode && this.measuredWidthVp >= 520;
  }

  @Computed
  get cropCircleSizeVp(): number {
    const w = this.measuredWidthVp > 180 ? this.measuredWidthVp : ART_VENN_ADAPTIVE.windowWidthVp;
    if (this.useSideBySideCropper) {
      const leftColW = Math.max(160, (w - 60) * 0.48 - 16);
      return Math.max(160, Math.min(232, Math.floor(leftColW)));
    }
    const singleColW = Math.max(180, w - HARMONY_SPACING.sideMarginVp * 2 - 16);
    return Math.max(180, Math.min(232, Math.floor(singleColW)));
  }

  @Builder
  MiniAvatarCircle(sizeVp: number) {
    Stack({ alignContent: Alignment.Center }) {
      if (this.store.sourceUri.length > 0 && !this.store.sourceUri.startsWith('memory://')) {
        Image(this.store.sourceUri)
          .width(sizeVp)
          .height(sizeVp)
          .objectFit(ImageFit.Cover)
          .scale({ x: this.store.zoom, y: this.store.zoom })
          .rotate({ angle: this.store.rotationQuarterTurns * 90 + this.store.fineAngleDeg })
          .translate({
            x: this.store.panX * (sizeVp * 0.32),
            y: this.store.panY * (sizeVp * 0.32)
          })
      } else {
        Text(this.previewDisplayName.slice(0, 1))
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(Math.max(10, Math.round(sizeVp * 0.42)))
          .fontColor(this.palette.ink)
          .rotate({ angle: this.store.rotationQuarterTurns * 90 + this.store.fineAngleDeg })
      }
    }
    .width(sizeVp)
    .height(sizeVp)
    .borderRadius(sizeVp / 2)
    .clip(true)
    .backgroundColor(this.palette.slot)
    .border({ width: 0.6, color: this.palette.borderRule })
  }

  @Builder
  AvatarStageAndPreviewColumn() {
    Column({ space: 14 }) {
      // 1:1 Circular Crop Preview Stage on Mat Ground (interactive pan + pinch)
      Stack({ alignContent: Alignment.Center }) {
        Stack({ alignContent: Alignment.Center }) {
          if (this.store.sourceUri.length > 0 && !this.store.sourceUri.startsWith('memory://')) {
            Image(this.store.sourceUri)
              .width(this.cropCircleSizeVp)
              .height(this.cropCircleSizeVp)
              .objectFit(ImageFit.Cover)
              .scale({ x: this.store.zoom, y: this.store.zoom })
              .rotate({ angle: this.store.rotationQuarterTurns * 90 + this.store.fineAngleDeg })
              .translate({ x: this.store.panX * 76, y: this.store.panY * 76 })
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
            .width(this.cropCircleSizeVp)
            .height(this.cropCircleSizeVp)
            .justifyContent(FlexAlign.Center)
            .backgroundColor(this.palette.grouped)
            .scale({ x: this.store.zoom, y: this.store.zoom })
            .rotate({ angle: this.store.rotationQuarterTurns * 90 + this.store.fineAngleDeg })
            .translate({ x: this.store.panX * 48, y: this.store.panY * 48 })
          }
        }
        .width(this.cropCircleSizeVp)
        .height(this.cropCircleSizeVp)
        .borderRadius(this.cropCircleSizeVp / 2)
        .clip(true)

        Row()
          .width(this.cropCircleSizeVp)
          .height(this.cropCircleSizeVp)
          .borderRadius(this.cropCircleSizeVp / 2)
          .border({ width: 1.5, color: this.palette.seal })
          .hitTestBehavior(HitTestMode.None)
      }
      .width('100%')
      .height(this.cropCircleSizeVp + 22)
      .borderRadius(16)
      .backgroundColor(this.palette.mat)
      .gesture(
        GestureGroup(
          GestureMode.Parallel,
          PanGesture({ distance: 4 })
            .onActionStart(() => {
              this.panStartX = this.store.panX;
              this.panStartY = this.store.panY;
            })
            .onActionUpdate((e: GestureEvent) => {
              this.store.setPan(
                this.panStartX + e.offsetX / 110.0,
                this.panStartY + e.offsetY / 110.0
              );
            }),
          PinchGesture()
            .onActionStart(() => {
              this.pinchStartZoom = this.store.zoom;
            })
            .onActionUpdate((e: GestureEvent) => {
              this.store.setZoom(this.pinchStartZoom * e.scale);
            })
        )
      )

      Row({ space: this.useSideBySideCropper ? 10 : 14 }) {
        this.MiniAvatarCircle(this.cropCircleSizeVp < 210 ? 52 : 64)

        Column({ space: 5 }) {
          Row({ space: 6 }) {
            Text(this.previewDisplayName)
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(17)
              .fontColor(this.palette.ink)
              .flexShrink(1)
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
            if (this.previewStudioName.length > 0) {
              ArtVennWoodenPlaque({ studioName: this.previewStudioName })
            }
          }
          .width('100%')
          Text('72 · 36 · 22 多尺寸实景预览')
            .fontSize(11)
            .fontColor(this.palette.inkThird)
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
        }
        .alignItems(HorizontalAlign.Start)
        .layoutWeight(1)

        Row({ space: 8 }) {
          this.MiniAvatarCircle(36)
          this.MiniAvatarCircle(22)
        }
        .alignItems(VerticalAlign.Bottom)
      }
      .width('100%')
      .padding(12)
      .borderRadius(16)
      .backgroundColor(this.palette.raised)
      .border({ width: 0.5, color: this.palette.borderRule })
    }
    .width('100%')
  }

  @Builder
  AvatarControlsColumn() {
    Column({ space: 14 }) {
      Flex({ wrap: FlexWrap.Wrap }) {
        Button('选择照片')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.grouped)
          .fontColor(this.palette.ink)
          .fontSize(13)
          .height(36)
          .margin({ right: 8, bottom: 8 })
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.onPickPhoto();
          })

        if (this.qaShowcaseEnabled) {
          Button('模拟样图')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.sealWash)
            .fontColor(this.palette.seal)
            .fontSize(13)
            .height(36)
            .margin({ right: 8, bottom: 8 })
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.store.selectSourceBitmap(buildXuanSampleBitmap(512, 512));
            })
        }

        Button('旋转 90°')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.grouped)
          .fontColor(this.palette.ink)
          .fontSize(13)
          .height(36)
          .margin({ right: 8, bottom: 8 })
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.store.rotate90();
          })

        Button('复原')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.grouped)
          .fontColor(this.palette.inkSecond)
          .fontSize(13)
          .height(36)
          .margin({ bottom: 8 })
          .onClick(() => {
            this.store.resetAdjustments();
          })
      }
      .width('100%')

      Column({ space: 10 }) {
        Row() {
          Text('取景').fontSize(13).fontColor(this.palette.inkSecond).constraintSize({ minWidth: 48 }).maxLines(1)
          Slider({ value: this.store.zoom, min: 1.0, max: 4.0, step: 0.05 })
            .selectedColor(this.palette.seal)
            .layoutWeight(1)
            .onChange((val: number) => {
              this.store.setZoom(val);
            })
          Text(`${this.store.zoom.toFixed(1)}×`).fontSize(12).fontColor(this.palette.inkThird).constraintSize({ minWidth: 44 }).maxLines(1).textAlign(TextAlign.End)
        }
        .width('100%')

        Row() {
          Text('校正').fontSize(13).fontColor(this.palette.inkSecond).constraintSize({ minWidth: 48 }).maxLines(1)
          Slider({ value: this.store.fineAngleDeg, min: -45, max: 45, step: 1 })
            .selectedColor(this.palette.seal)
            .layoutWeight(1)
            .onChange((val: number) => {
              this.store.fineAngleDeg = Math.round(val);
            })
          Text(`${Math.round(this.store.fineAngleDeg)}°`).fontSize(12).fontColor(this.palette.inkThird).constraintSize({ minWidth: 44 }).maxLines(1).textAlign(TextAlign.End)
        }
        .width('100%')

        Row() {
          Text('光线').fontSize(13).fontColor(this.palette.inkSecond).constraintSize({ minWidth: 48 }).maxLines(1)
          Slider({ value: this.store.exposure, min: -1.0, max: 1.0, step: 0.05 })
            .selectedColor(this.palette.seal)
            .layoutWeight(1)
            .onChange((val: number) => {
              this.store.exposure = Math.round(val * 100) / 100;
            })
          Text(`${Math.round(this.store.exposure * 100)}`).fontSize(12).fontColor(this.palette.inkThird).constraintSize({ minWidth: 44 }).maxLines(1).textAlign(TextAlign.End)
        }
        .width('100%')

        Row() {
          Text('对比').fontSize(13).fontColor(this.palette.inkSecond).constraintSize({ minWidth: 48 }).maxLines(1)
          Slider({ value: this.store.contrast, min: -1.0, max: 1.0, step: 0.05 })
            .selectedColor(this.palette.seal)
            .layoutWeight(1)
            .onChange((val: number) => {
              this.store.contrast = Math.round(val * 100) / 100;
            })
          Text(`${Math.round(this.store.contrast * 100)}`).fontSize(12).fontColor(this.palette.inkThird).constraintSize({ minWidth: 44 }).maxLines(1).textAlign(TextAlign.End)
        }
        .width('100%')
      }
      .width('100%')

      Flex({ wrap: FlexWrap.Wrap }) {
        ForEach(PROFILE_TONE_OPTIONS, (opt: ProfileToneOption) => {
          Text(opt.label)
            .fontSize(13)
            .fontWeight(this.store.tonePreset === opt.id ? FontWeight.Medium : FontWeight.Normal)
            .fontColor(this.store.tonePreset === opt.id ? this.palette.onSeal : this.palette.inkSecond)
            .padding({ left: 13, right: 13, top: 7, bottom: 7 })
            .margin({ right: 8, bottom: 8 })
            .borderRadius(HARMONY_RADII.filterCellVp)
            .backgroundColor(this.store.tonePreset === opt.id ? this.palette.seal : this.palette.grouped)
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
            : '保存头像'
      )
        .type(ButtonType.Capsule)
        .backgroundColor(this.palette.seal)
        .fontColor(this.palette.onSeal)
        .fontSize(15)
        .fontWeight(FontWeight.Medium)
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
    .width('100%')
  }

  build() {
    Scroll() {
      if (this.useSideBySideCropper) {
        Row({ space: 20 }) {
          Column() {
            this.AvatarStageAndPreviewColumn()
          }
          .layoutWeight(48)

          Column() {
            this.AvatarControlsColumn()
          }
          .layoutWeight(52)
        }
        .width('100%')
        .alignItems(VerticalAlign.Top)
        .padding({ left: 20, right: 20, top: 10, bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 24 })
      } else {
        Column({ space: 16 }) {
          this.AvatarStageAndPreviewColumn()
          this.AvatarControlsColumn()
        }
        .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 10, bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 24 })
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
    .onAreaChange((_oldArea: Area, newArea: Area) => {
      const w = Number(newArea.width);
      if (Number.isFinite(w) && w > 180 && Math.abs(w - this.measuredWidthVp) >= 1) {
        this.measuredWidthVp = w;
      }
    })
  }
}
