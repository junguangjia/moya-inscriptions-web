import {
  ART_VENN_ADAPTIVE,
  ART_VENN_WINDOW_INSETS,
  ArtVennArtworkPlate,
  ArtVennFontRegistry,
  ArtVennHaptics,
  ArtVennWoodenPlaque,
  HARMONY_RADII,
  HARMONY_SPACING,
  HarmonyPalette,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import { buildXuanSampleBitmap, PROFILE_TONE_OPTIONS, ProfileToneOption } from '../editors/ProfileMediaPipeline';
import { CoverEditorStore } from '../state/CoverEditorStore';

/**
 * Full Profile Background Cover Cropper (`BackgroundCropper` — Section G.2 / HM09):
 * - Frames `主页照片` (`竖屏` phone & `宽屏` tablet/foldable slots) directly beneath the live
 *   lower-left `PageWords` identity overlay (`头像` + `昵称` + `斋号` wooden plaque + `简介` + `关注/粉丝`),
 *   automatically dimming the overlay to `0.35` while dragging so the full photo remains visible!
 * - Interactive 1-finger pan, zoom, rotate, light, and calligraphic tones + 4-step receipt progress.
 */
@ComponentV2
export struct CoverEditorSheet {
  @Param @Require store: CoverEditorStore;
  @Param previewDisplayName: string = '林清远';
  @Param previewStudioName: string = '清远斋';
  @Param previewBio: string = '临池学书，尤嗜汉隶摩崖与晋唐行草。';
  @Param isDark: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param onPickPhoto: () => void = () => {};
  @Param onSaved: () => void = () => {};

  @Local private draggingStage: boolean = false;
  @Local private measuredWidthVp: number = 0;
  private panStartX: number = 0;
  private panStartY: number = 0;

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Computed
  get useSideBySideCoverEditor(): boolean {
    return !ART_VENN_ADAPTIVE.isHoverMode && this.measuredWidthVp >= 520;
  }

  @Builder
  CoverStageColumn() {
    Column({ space: 12 }) {
      // Dual Slot Mode Bar (`竖屏主页` / `宽屏折叠`) + Live Identity Overlay Toggle
      Flex({ wrap: FlexWrap.Wrap, justifyContent: FlexAlign.SpaceBetween, alignItems: ItemAlign.Center }) {
        Row({ space: 8 }) {
          Text('竖屏主页')
            .fontSize(13)
            .fontWeight(this.store.previewViewport === 'phone' ? FontWeight.Medium : FontWeight.Normal)
            .fontColor(this.store.previewViewport === 'phone' ? this.palette.onSeal : this.palette.inkSecond)
            .padding({ left: 13, right: 13, top: 8, bottom: 8 })
            .borderRadius(HARMONY_RADII.capsuleVp)
            .backgroundColor(this.store.previewViewport === 'phone' ? this.palette.seal : this.palette.grouped)
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.store.previewViewport = 'phone';
            })

          Text('宽屏 / 展开')
            .fontSize(13)
            .fontWeight(this.store.previewViewport === 'desktop' ? FontWeight.Medium : FontWeight.Normal)
            .fontColor(this.store.previewViewport === 'desktop' ? this.palette.onSeal : this.palette.inkSecond)
            .padding({ left: 13, right: 13, top: 8, bottom: 8 })
            .borderRadius(HARMONY_RADII.capsuleVp)
            .backgroundColor(this.store.previewViewport === 'desktop' ? this.palette.seal : this.palette.grouped)
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.store.previewViewport = 'desktop';
            })
        }
        .margin({ right: 8, bottom: 6 })

        Text(this.store.showGuides ? '名号：显' : '名号：隐')
          .fontSize(12)
          .fontColor(this.store.showGuides ? this.palette.seal : this.palette.inkThird)
          .padding({ left: 10, right: 10, top: 8, bottom: 8 })
          .borderRadius(HARMONY_RADII.filterCellVp)
          .backgroundColor(this.palette.grouped)
          .margin({ bottom: 6 })
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.store.toggleGuides();
          })
      }
      .width('100%')

      // Framing Stage with Live Lower-Left `PageWords` Profile Identity Group Overlay!
      Stack({ alignContent: Alignment.BottomStart }) {
        if (this.store.sourceUri.length > 0 && !this.store.sourceUri.startsWith('memory://')) {
          Image(this.store.sourceUri)
            .width('100%')
            .height('100%')
            .objectFit(ImageFit.Cover)
            .scale({ x: this.store.zoom, y: this.store.zoom })
            .rotate({ angle: this.store.rotationQuarterTurns * 90 + this.store.fineAngleDeg })
            .translate({ x: this.store.panX * 90, y: this.store.panY * 68 })
        } else if (this.qaShowcaseEnabled) {
          Stack({ alignContent: Alignment.Center }) {
            ArtVennArtworkPlate({
              itemId: 'profile-cover-preview',
              mediaId: 'profile-cover-preview',
              title: this.previewDisplayName,
              subtitle: this.previewStudioName,
              isDark: true,
              allowQaShowcase: this.qaShowcaseEnabled
            })
              .width('100%')
              .height('100%')
              .scale({ x: this.store.zoom, y: this.store.zoom })
              .rotate({ angle: this.store.rotationQuarterTurns * 90 + this.store.fineAngleDeg })
              .translate({ x: this.store.panX * 72, y: this.store.panY * 56 })
          }
          .width('100%')
          .height('100%')
        } else {
          Column({ space: 6 }) {
            Text('主页背景构图画布')
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(18)
              .fontColor('#F4F0E6')
            Text('点击下方「选择照片」装裱主页封面')
              .fontSize(12)
              .fontColor('#CCF4F0E6')
          }
          .width('100%')
          .height('100%')
          .justifyContent(FlexAlign.Center)
          .backgroundColor('#2A2824')
        }

        Column()
          .width('100%')
          .height('58%')
          .linearGradient({
            angle: 180,
            colors: [
              ['#00000000', 0.0],
              ['#3D000000', 0.48],
              ['#8F000000', 1.0]
            ]
          })
          .hitTestBehavior(HitTestMode.None)

        if (this.store.showGuides) {
          Column({ space: 8 }) {
            Row({ space: 10 }) {
              Row() {
                Text(Array.from(this.previewDisplayName.trim())[0] ?? '书')
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(17)
                  .fontColor('#F4F0E6')
              }
              .width(46)
              .height(46)
              .borderRadius(23)
              .backgroundColor('#5524231F')
              .border({ width: 1, color: '#66F4F0E6' })
              .justifyContent(FlexAlign.Center)

              Column({ space: 4 }) {
                Row({ space: 6 }) {
                  Text(this.previewDisplayName)
                    .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                    .fontSize(18)
                    .fontColor('#F4F0E6')
                    .flexShrink(1)
                    .maxLines(1)
                    .textOverflow({ overflow: TextOverflow.Ellipsis })
                  if (this.previewStudioName.length > 0) {
                    ArtVennWoodenPlaque({ studioName: this.previewStudioName })
                  }
                }
                .width('100%')
                Text('拖动画面可调整主页照片取景重心')
                  .fontSize(11)
                  .fontColor('#CCF4F0E6')
              }
              .alignItems(HorizontalAlign.Start)
            }

            Text(this.previewBio)
              .fontSize(12)
              .lineHeight(17)
              .fontColor('#E6F4F0E6')
              .maxLines(2)
          }
          .alignItems(HorizontalAlign.Start)
          .padding({ left: 16, right: 16, bottom: 16 })
          .opacity(this.draggingStage ? 0.35 : 1.0)
          .animation({ duration: 150, curve: Curve.FastOutSlowIn })
          .hitTestBehavior(HitTestMode.None)
        }
      }
      .width('100%')
      .height(this.store.previewViewport === 'phone' ? 276 : 204)
      .borderRadius(18)
      .clip(true)
      .border({ width: 0.8, color: this.palette.borderRule })
      .gesture(
        PanGesture({ distance: 4 })
          .onActionStart(() => {
            this.draggingStage = true;
            this.panStartX = this.store.panX;
            this.panStartY = this.store.panY;
          })
          .onActionUpdate((e: GestureEvent) => {
            this.store.setPan(
              this.panStartX + e.offsetX / 130.0,
              this.panStartY + e.offsetY / 110.0
            );
          })
          .onActionEnd(() => {
            this.draggingStage = false;
          })
          .onActionCancel(() => {
            this.draggingStage = false;
          })
      )
    }
    .width('100%')
  }

  @Builder
  CoverControlsColumn() {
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
              this.store.selectSourceBitmap(buildXuanSampleBitmap(960, 720));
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
          Text('缩放').fontSize(13).fontColor(this.palette.inkSecond).constraintSize({ minWidth: 48 }).maxLines(1)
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
          Text('水平').fontSize(13).fontColor(this.palette.inkSecond).constraintSize({ minWidth: 48 }).maxLines(1)
          Slider({ value: this.store.panX, min: -1.0, max: 1.0, step: 0.05 })
            .selectedColor(this.palette.seal)
            .layoutWeight(1)
            .onChange((val: number) => {
              this.store.setPan(val, this.store.panY);
            })
          Text(`${Math.round(this.store.panX * 100)}`).fontSize(12).fontColor(this.palette.inkThird).constraintSize({ minWidth: 44 }).maxLines(1).textAlign(TextAlign.End)
        }
        .width('100%')

        Row() {
          Text('垂直').fontSize(13).fontColor(this.palette.inkSecond).constraintSize({ minWidth: 48 }).maxLines(1)
          Slider({ value: this.store.panY, min: -1.0, max: 1.0, step: 0.05 })
            .selectedColor(this.palette.seal)
            .layoutWeight(1)
            .onChange((val: number) => {
              this.store.setPan(this.store.panX, val);
            })
          Text(`${Math.round(this.store.panY * 100)}`).fontSize(12).fontColor(this.palette.inkThird).constraintSize({ minWidth: 44 }).maxLines(1).textAlign(TextAlign.End)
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
              this.store.tonePreset = opt.id;
            })
        }, (opt: ProfileToneOption) => `cv_tone_${opt.id}`)
      }
      .width('100%')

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

      Flex({ wrap: FlexWrap.Wrap, alignItems: ItemAlign.Center }) {
        Button('移除照片')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.grouped)
          .fontColor(this.palette.inkSecond)
          .height(46)
          .margin({ right: 12, bottom: 8 })
          .enabled(!this.store.saving)
          .onClick(async () => {
            const ok = await this.store.removeCover();
            if (ok) {
              this.onSaved();
            }
          })

        Button(this.store.saving ? '正在保存…' : '保存主页照片')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.seal)
          .fontColor(this.palette.onSeal)
          .fontSize(15)
          .fontWeight(FontWeight.Medium)
          .height(46)
          .constraintSize({ minWidth: 132 })
          .flexGrow(1)
          .margin({ bottom: 8 })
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
    .width('100%')
  }

  build() {
    Scroll() {
      if (this.useSideBySideCoverEditor) {
        Row({ space: 20 }) {
          Column() {
            this.CoverStageColumn()
          }
          .layoutWeight(48)

          Column() {
            this.CoverControlsColumn()
          }
          .layoutWeight(52)
        }
        .width('100%')
        .alignItems(VerticalAlign.Top)
        .padding({ left: 20, right: 20, top: 10, bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 24 })
      } else {
        Column({ space: 16 }) {
          this.CoverStageColumn()
          this.CoverControlsColumn()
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
