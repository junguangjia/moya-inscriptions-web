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
  HdsSegmentControl,
  HdsSegmentOption,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import {
  PROFILE_TONE_OPTIONS,
  ProfileToneOption,
  RgbaSourceBitmap,
  buildXuanSampleBitmap
} from '../editors/ProfileMediaPipeline';
import {
  downsampleProfileBitmap,
  releaseProfilePixelMapSafe,
  renderProfileColorGradedPixelMap
} from '../editors/ProfilePreviewRenderer';
import { CoverEditorStore } from '../state/CoverEditorStore';

const COVER_DECK_TABS: ReadonlyArray<HdsSegmentOption> = [
  { id: 'frame', label: '取景构图' },
  { id: 'tone', label: '光线纸调' }
];

/**
 * Ground-up native HarmonyOS 6 Profile Background Cover Studio (`CoverEditorSheet` — r14):
 * - Zero outer `Scroll` fighting direct touch gestures!
 * - Smooth 1-finger pan + 2-finger pinch (`1.0×..4.0×`) + double-tap reset directly on
 *   the live cover stage (eliminating clumsy manual X/Y sliders).
 * - True GPU `PixelMap` live preview reflecting exposure, contrast, and 4 calligraphic tones.
 * - Live lower-left `PageWords` identity preview dimming cleanly to `0.25` during gestures
 *   alongside subtle rule-of-thirds guides, plus 4-step receipt progress bar.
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

  @Local private activeDeckTab: 'frame' | 'tone' = 'frame';
  @Local private gesturingStage: boolean = false;
  @Local private measuredWidthVp: number = 0;
  @Local private gradedPixelMap: PixelMap | undefined = undefined;

  private workingBitmap: RgbaSourceBitmap | undefined = undefined;
  private retiredMaps: PixelMap[] = [];
  private renderTimer: number = -1;
  private panStartX: number = 0;
  private panStartY: number = 0;
  private pinchStartZoom: number = 1.0;

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Computed
  get useSideBySideCoverEditor(): boolean {
    return !ART_VENN_ADAPTIVE.isHoverMode && this.measuredWidthVp >= 560;
  }

  aboutToAppear(): void {
    this.rebuildWorkingBitmap();
    this.rebuildGradedPixelMap();
  }

  aboutToDisappear(): void {
    if (this.renderTimer !== -1) {
      clearTimeout(this.renderTimer);
      this.renderTimer = -1;
    }
    releaseProfilePixelMapSafe(this.gradedPixelMap);
    this.gradedPixelMap = undefined;
    for (let i = 0; i < this.retiredMaps.length; i++) {
      releaseProfilePixelMapSafe(this.retiredMaps[i]);
    }
    this.retiredMaps = [];
  }

  @Monitor('store.bitmapRevision', 'store.sourceUri')
  onSourceBitmapChanged(): void {
    this.rebuildWorkingBitmap();
    this.rebuildGradedPixelMap();
  }

  @Monitor('store.exposure', 'store.contrast', 'store.tonePreset')
  onToneChanged(): void {
    this.scheduleGradedRebuild();
  }

  private retireLater(oldPm: PixelMap | undefined): void {
    if (oldPm === undefined) {
      return;
    }
    this.retiredMaps.push(oldPm);
    while (this.retiredMaps.length > 2) {
      releaseProfilePixelMapSafe(this.retiredMaps.shift());
    }
  }

  private rebuildWorkingBitmap(): void {
    const src = this.store.getSourceBitmap();
    this.workingBitmap = src !== undefined ? downsampleProfileBitmap(src, 420) : undefined;
  }

  private scheduleGradedRebuild(): void {
    if (this.renderTimer !== -1) {
      return;
    }
    this.renderTimer = setTimeout(() => {
      this.renderTimer = -1;
      this.rebuildGradedPixelMap();
    }, 32);
  }

  private rebuildGradedPixelMap(): void {
    if (this.workingBitmap === undefined) {
      const old = this.gradedPixelMap;
      this.gradedPixelMap = undefined;
      this.retireLater(old);
      return;
    }
    const nextPm = renderProfileColorGradedPixelMap(
      this.workingBitmap,
      this.store.exposure,
      this.store.contrast,
      this.store.tonePreset
    );
    if (nextPm !== undefined) {
      const old = this.gradedPixelMap;
      this.gradedPixelMap = nextPm;
      this.retireLater(old);
    }
  }

  @Builder
  CoverInteractiveStage() {
    Column({ space: 8 }) {
      // Compact darkroom top action strip
      Row({ space: 6 }) {
        Row({ space: 4 }) {
          Text('竖屏')
            .fontSize(12)
            .fontWeight(this.store.previewViewport === 'phone' ? FontWeight.Medium : FontWeight.Normal)
            .fontColor(this.store.previewViewport === 'phone' ? '#FFFFFF' : '#BDB5A8')
            .padding({ left: 10, right: 10, top: 6, bottom: 6 })
            .borderRadius(14)
            .backgroundColor(this.store.previewViewport === 'phone' ? this.palette.seal : Color.Transparent)
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.store.previewViewport = 'phone';
            })

          Text('宽屏')
            .fontSize(12)
            .fontWeight(this.store.previewViewport === 'desktop' ? FontWeight.Medium : FontWeight.Normal)
            .fontColor(this.store.previewViewport === 'desktop' ? '#FFFFFF' : '#BDB5A8')
            .padding({ left: 10, right: 10, top: 6, bottom: 6 })
            .borderRadius(14)
            .backgroundColor(this.store.previewViewport === 'desktop' ? this.palette.seal : Color.Transparent)
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.store.previewViewport = 'desktop';
            })
        }
        .padding(2)
        .borderRadius(16)
        .backgroundColor('#2B2824')

        Row({ space: 4 }) {
          SymbolGlyph($r('sys.symbol.picture'))
            .fontSize(13)
            .fontColor(['#F4F0E6'])
          Text(this.store.hasSelectedPhoto() ? '换图' : '选照片')
            .fontSize(12)
            .fontColor('#F4F0E6')
        }
        .height(32)
        .padding({ left: 10, right: 10 })
        .borderRadius(HARMONY_RADII.capsuleVp)
        .backgroundColor('#332E29')
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.onPickPhoto();
        })

        if (this.qaShowcaseEnabled) {
          Text('样图')
            .fontSize(12)
            .fontColor('#E28A6F')
            .height(32)
            .padding({ left: 9, right: 9 })
            .borderRadius(HARMONY_RADII.capsuleVp)
            .backgroundColor('#332E29')
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.store.selectSourceBitmap(buildXuanSampleBitmap(960, 720));
            })
        }

        Blank()

        Row() {
          SymbolGlyph(this.store.showGuides ? $r('sys.symbol.eye') : $r('sys.symbol.eye_slash'))
            .fontSize(14)
            .fontColor([this.store.showGuides ? '#E28A6F' : '#A8A093'])
        }
        .width(32)
        .height(32)
        .borderRadius(16)
        .justifyContent(FlexAlign.Center)
        .backgroundColor('#332E29')
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.store.toggleGuides();
        })

        Row() {
          SymbolGlyph($r('sys.symbol.arrow_clockwise'))
            .fontSize(14)
            .fontColor(['#F4F0E6'])
        }
        .width(32)
        .height(32)
        .borderRadius(16)
        .justifyContent(FlexAlign.Center)
        .backgroundColor('#332E29')
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.store.rotate90();
        })
      }
      .width('100%')
      .padding({ left: 14, right: 14, top: 10 })

      // Interactive Cover Viewport Frame (1-finger pan + 2-finger pinch + double-tap reset)
      Stack({ alignContent: Alignment.Center }) {
        Stack({ alignContent: Alignment.BottomStart }) {
          if (this.gradedPixelMap !== undefined) {
            Image(this.gradedPixelMap)
              .width('100%')
              .height('100%')
              .objectFit(ImageFit.Cover)
              .syncLoad(true)
              .draggable(false)
              .scale({ x: this.store.zoom, y: this.store.zoom })
              .rotate({ angle: this.store.rotationQuarterTurns * 90 + this.store.fineAngleDeg })
              .translate({ x: this.store.panX * 96, y: this.store.panY * 72 })
          } else if (this.store.sourceUri.length > 0 && !this.store.sourceUri.startsWith('memory://')) {
            Image(this.store.sourceUri)
              .width('100%')
              .height('100%')
              .objectFit(ImageFit.Cover)
              .draggable(false)
              .scale({ x: this.store.zoom, y: this.store.zoom })
              .rotate({ angle: this.store.rotationQuarterTurns * 90 + this.store.fineAngleDeg })
              .translate({ x: this.store.panX * 96, y: this.store.panY * 72 })
          } else if (this.qaShowcaseEnabled) {
            ArtVennArtworkPlate({
              itemId: 'qa-synthetic-shimen',
              mediaId: 'qa-m-bg-1',
              title: this.previewDisplayName,
              subtitle: this.previewStudioName,
              isDark: true,
              allowQaShowcase: this.qaShowcaseEnabled
            })
              .width('100%')
              .height('100%')
              .scale({ x: this.store.zoom, y: this.store.zoom })
              .rotate({ angle: this.store.rotationQuarterTurns * 90 + this.store.fineAngleDeg })
              .translate({ x: this.store.panX * 80, y: this.store.panY * 60 })
          } else {
            Column({ space: 8 }) {
              SymbolGlyph($r('sys.symbol.picture'))
                .fontSize(28)
                .fontColor(['#A8A093'])
              Text('选择主页背景照片')
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(17)
                .fontColor('#F4F0E6')
              Text('单指拖动取景 · 双指缩放 · 双击复原')
                .fontSize(11)
                .fontColor('#A8A093')
            }
            .width('100%')
            .height('100%')
            .justifyContent(FlexAlign.Center)
            .backgroundColor('#23211D')
            .onClick(() => {
              this.onPickPhoto();
            })
          }

          // Rule-of-thirds guides appearing smoothly while gesturing
          if (this.gesturingStage) {
            Column() {
              Row().width('100%').layoutWeight(1).border({ width: { bottom: 0.6 }, color: '#66F4F0E6' })
              Row().width('100%').layoutWeight(1).border({ width: { bottom: 0.6 }, color: '#66F4F0E6' })
              Row().width('100%').layoutWeight(1)
            }
            .width('100%')
            .height('100%')
            .hitTestBehavior(HitTestMode.None)

            Row() {
              Column().height('100%').layoutWeight(1).border({ width: { right: 0.6 }, color: '#66F4F0E6' })
              Column().height('100%').layoutWeight(1).border({ width: { right: 0.6 }, color: '#66F4F0E6' })
              Column().height('100%').layoutWeight(1)
            }
            .width('100%')
            .height('100%')
            .hitTestBehavior(HitTestMode.None)
          }

          // Subtle readability gradient matching live ProfileScreen cover backdrop
          Column()
            .width('100%')
            .height('54%')
            .linearGradient({
              angle: 180,
              colors: [
                ['#00000000', 0.0],
                ['#42000000', 0.48],
                ['#94000000', 1.0]
              ]
            })
            .hitTestBehavior(HitTestMode.None)

          if (this.store.showGuides) {
            Column({ space: 6 }) {
              Row({ space: 10 }) {
                Row() {
                  Text(Array.from(this.previewDisplayName.trim())[0] ?? '书')
                    .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                    .fontSize(16)
                    .fontColor('#F4F0E6')
                }
                .width(42)
                .height(42)
                .borderRadius(21)
                .backgroundColor('#5524231F')
                .border({ width: 1, color: '#66F4F0E6' })
                .justifyContent(FlexAlign.Center)

                Column({ space: 3 }) {
                  Row({ space: 6 }) {
                    Text(this.previewDisplayName)
                      .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                      .fontSize(17)
                      .fontColor('#F4F0E6')
                      .maxLines(1)
                      .textOverflow({ overflow: TextOverflow.Ellipsis })
                      .flexShrink(1)
                    if (this.previewStudioName.length > 0) {
                      ArtVennWoodenPlaque({ studioName: this.previewStudioName })
                    }
                  }
                  Text(`${this.store.zoom.toFixed(1)}× · ${this.store.rotationQuarterTurns * 90 + Math.round(this.store.fineAngleDeg)}°`)
                    .fontSize(11)
                    .fontColor('#CCF4F0E6')
                }
                .alignItems(HorizontalAlign.Start)
                .layoutWeight(1)
              }

              Text(this.previewBio)
                .fontSize(12)
                .lineHeight(17)
                .fontColor('#E6F4F0E6')
                .maxLines(2)
            }
            .width('100%')
            .alignItems(HorizontalAlign.Start)
            .padding({ left: 16, right: 16, bottom: 14 })
            .opacity(this.gesturingStage ? 0.25 : 1.0)
            .animation({ duration: 150, curve: Curve.FastOutSlowIn })
            .hitTestBehavior(HitTestMode.None)
          }
        }
        .width(this.store.previewViewport === 'phone' ? '82%' : '94%')
        .aspectRatio(this.store.previewViewport === 'phone' ? 0.85 : 1.33)
        .constraintSize({ maxHeight: '94%' })
        .borderRadius(16)
        .clip(true)
        .border({ width: 1.0, color: this.gesturingStage ? '#CE6F54' : '#403C36' })
        .gesture(
          GestureGroup(
            GestureMode.Parallel,
            TapGesture({ count: 2 })
              .onAction(() => {
                ArtVennHaptics.trigger('selection_tick');
                this.store.setZoom(1.0);
                this.store.setPan(0, 0);
              }),
            PanGesture({ distance: 2 })
              .onActionStart(() => {
                this.gesturingStage = true;
                this.panStartX = this.store.panX;
                this.panStartY = this.store.panY;
              })
              .onActionUpdate((e: GestureEvent) => {
                this.store.setPan(
                  this.panStartX + e.offsetX / 120.0,
                  this.panStartY + e.offsetY / 100.0
                );
              })
              .onActionEnd(() => {
                this.gesturingStage = false;
              })
              .onActionCancel(() => {
                this.gesturingStage = false;
              }),
            PinchGesture()
              .onActionStart(() => {
                this.gesturingStage = true;
                this.pinchStartZoom = this.store.zoom;
              })
              .onActionUpdate((e: GestureEvent) => {
                this.store.setZoom(this.pinchStartZoom * e.scale);
              })
              .onActionEnd(() => {
                this.gesturingStage = false;
              })
              .onActionCancel(() => {
                this.gesturingStage = false;
              })
          )
        )
      }
      .width('100%')
      .layoutWeight(1)
      .padding({ left: 10, right: 10, bottom: 10 })
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#171613')
  }

  @Builder
  CoverControlDeck() {
    Column({ space: 12 }) {
      Row({ space: 8 }) {
        Column() {
          HdsSegmentControl({
            options: COVER_DECK_TABS,
            selectedId: this.activeDeckTab,
            isDark: this.isDark,
            onSelect: (id: string) => {
              this.activeDeckTab = id === 'tone' ? 'tone' : 'frame';
            }
          })
        }
        .layoutWeight(1)

        Text('复原')
          .fontSize(12)
          .fontColor(this.palette.inkSecond)
          .padding({ left: 10, right: 10, top: 7, bottom: 7 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.palette.grouped)
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.store.resetAdjustments();
          })
      }
      .width('100%')

      if (this.activeDeckTab === 'frame') {
        Column({ space: 10 }) {
          Row({ space: 8 }) {
            Text('缩放').fontSize(13).fontColor(this.palette.inkSecond).width(40)
            Slider({ value: this.store.zoom, min: 1.0, max: 4.0, step: 0.05 })
              .selectedColor(this.palette.seal)
              .trackColor(this.palette.slot)
              .layoutWeight(1)
              .onChange((v: number) => {
                this.store.setZoom(v);
              })
            Text(`${this.store.zoom.toFixed(1)}×`)
              .fontSize(12)
              .fontColor(this.palette.inkThird)
              .width(42)
              .textAlign(TextAlign.End)
          }
          .width('100%')

          Row({ space: 8 }) {
            Text('拉直').fontSize(13).fontColor(this.palette.inkSecond).width(40)
            Slider({ value: this.store.fineAngleDeg, min: -45, max: 45, step: 1 })
              .selectedColor(Math.abs(this.store.fineAngleDeg) > 0 ? this.palette.seal : this.palette.borderRule)
              .trackColor(this.palette.slot)
              .layoutWeight(1)
              .onChange((v: number) => {
                this.store.setFineAngleDeg(v);
              })
            Text(`${Math.round(this.store.fineAngleDeg)}°`)
              .fontSize(12)
              .fontColor(Math.abs(this.store.fineAngleDeg) > 0 ? this.palette.seal : this.palette.inkThird)
              .width(42)
              .textAlign(TextAlign.End)
              .onClick(() => {
                this.store.setFineAngleDeg(0);
              })
          }
          .width('100%')
        }
        .width('100%')
      } else {
        Column({ space: 10 }) {
          Row({ space: 8 }) {
            Text('光线').fontSize(13).fontColor(this.palette.inkSecond).width(40)
            Slider({ value: this.store.exposure, min: -1.0, max: 1.0, step: 0.05 })
              .selectedColor(Math.abs(this.store.exposure) > 0.01 ? this.palette.seal : this.palette.borderRule)
              .trackColor(this.palette.slot)
              .layoutWeight(1)
              .onChange((v: number) => {
                this.store.setExposure(v);
              })
            Text(`${Math.round(this.store.exposure * 100)}`)
              .fontSize(12)
              .fontColor(Math.abs(this.store.exposure) > 0.01 ? this.palette.seal : this.palette.inkThird)
              .width(42)
              .textAlign(TextAlign.End)
          }
          .width('100%')

          Row({ space: 8 }) {
            Text('对比').fontSize(13).fontColor(this.palette.inkSecond).width(40)
            Slider({ value: this.store.contrast, min: -1.0, max: 1.0, step: 0.05 })
              .selectedColor(Math.abs(this.store.contrast) > 0.01 ? this.palette.seal : this.palette.borderRule)
              .trackColor(this.palette.slot)
              .layoutWeight(1)
              .onChange((v: number) => {
                this.store.setContrast(v);
              })
            Text(`${Math.round(this.store.contrast * 100)}`)
              .fontSize(12)
              .fontColor(Math.abs(this.store.contrast) > 0.01 ? this.palette.seal : this.palette.inkThird)
              .width(42)
              .textAlign(TextAlign.End)
          }
          .width('100%')

          Row({ space: 8 }) {
            ForEach(PROFILE_TONE_OPTIONS, (opt: ProfileToneOption) => {
              Text(opt.label)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(13)
                .fontWeight(this.store.tonePreset === opt.id ? FontWeight.Medium : FontWeight.Normal)
                .fontColor(this.store.tonePreset === opt.id ? this.palette.onSeal : this.palette.ink)
                .layoutWeight(1)
                .textAlign(TextAlign.Center)
                .padding({ top: 7, bottom: 7 })
                .borderRadius(HARMONY_RADII.filterCellVp)
                .backgroundColor(this.store.tonePreset === opt.id ? this.palette.seal : this.palette.grouped)
                .onClick(() => {
                  ArtVennHaptics.trigger('selection_tick');
                  this.store.setTonePreset(opt.id);
                })
            }, (opt: ProfileToneOption) => `cv_tone_${opt.id}`)
          }
          .width('100%')
        }
        .width('100%')
      }

      if (this.store.receiptStep > 0 || this.store.receiptLabel.length > 0) {
        Column({ space: 5 }) {
          Progress({ value: this.store.receiptStep, total: 4, type: ProgressType.Linear })
            .color(this.palette.seal)
            .width('100%')
          Text(this.store.receiptLabel).fontSize(11).fontColor(this.palette.inkSecond).width('100%')
        }
        .width('100%')
      }

      if (this.store.fallbackDisplayNotice.length > 0) {
        Text(this.store.fallbackDisplayNotice).fontSize(11).fontColor(this.palette.inkSecond).width('100%')
      }
      if (this.store.errorMessage.length > 0) {
        Text(this.store.errorMessage).fontSize(12).fontColor(this.palette.seal).width('100%')
      }

      Row({ space: 10 }) {
        Button('移除')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.grouped)
          .fontColor(this.palette.inkSecond)
          .fontSize(14)
          .height(44)
          .constraintSize({ minWidth: 84 })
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
    .width('100%')
    .padding({
      left: HARMONY_SPACING.sideMarginVp,
      right: HARMONY_SPACING.sideMarginVp,
      top: 12,
      bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 14
    })
    .backgroundColor(this.palette.paper)
  }

  build() {
    Column() {
      if (this.useSideBySideCoverEditor) {
        Row({ space: 0 }) {
          Column() {
            this.CoverInteractiveStage()
          }
          .layoutWeight(56)
          .height('100%')

          Column() {
            this.CoverControlDeck()
          }
          .layoutWeight(44)
          .height('100%')
          .justifyContent(FlexAlign.SpaceBetween)
          .backgroundColor(this.palette.paper)
        }
        .width('100%')
        .height('100%')
      } else {
        Column({ space: 0 }) {
          Column() {
            this.CoverInteractiveStage()
          }
          .width('100%')
          .layoutWeight(1)

          this.CoverControlDeck()
        }
        .width('100%')
        .height('100%')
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
