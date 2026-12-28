import {
  ART_VENN_ADAPTIVE,
  ART_VENN_WINDOW_INSETS,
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
import { AvatarEditorStore } from '../state/AvatarEditorStore';

const AVATAR_DECK_TABS: ReadonlyArray<HdsSegmentOption> = [
  { id: 'frame', label: '取景构图' },
  { id: 'tone', label: '光线纸调' }
];

/**
 * Ground-up native HarmonyOS 6 Avatar Studio (`AvatarEditorSheet` — r14):
 * - Non-scrolling gesture-clean stage (zero `Scroll` vs `PanGesture` conflict!).
 * - Live GPU `PixelMap` stage rendering real exposure, contrast, and 4 calligraphic tones
 *   with silky 1-finger pan, 2-finger pinch (`1.0×..4.0×`), and double-tap reset.
 * - Real Canvas circular cutout scrim + subtle rule-of-thirds reticle while dragging.
 * - Compact live multi-size preview (`44 / 28 / 20vp`) + 2-tab bottom deck (`取景构图 | 光线纸调`).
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

  @Local private activeDeckTab: 'frame' | 'tone' = 'frame';
  @Local private draggingStage: boolean = false;
  @Local private measuredWidthVp: number = 0;
  @Local private stageW: number = 320;
  @Local private stageH: number = 280;
  @Local private gradedPixelMap: PixelMap | undefined = undefined;

  private workingBitmap: RgbaSourceBitmap | undefined = undefined;
  private retiredMaps: PixelMap[] = [];
  private renderTimer: number = -1;
  private pinchStartZoom: number = 1.0;
  private panStartX: number = 0;
  private panStartY: number = 0;

  private readonly maskSettings: RenderingContextSettings = new RenderingContextSettings(true);
  private readonly maskCtx: CanvasRenderingContext2D = new CanvasRenderingContext2D(this.maskSettings);

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Computed
  get useSideBySideCropper(): boolean {
    return !ART_VENN_ADAPTIVE.isHoverMode && this.measuredWidthVp >= 560;
  }

  @Computed
  get cropCircleDiameterVp(): number {
    const bound = Math.min(this.stageW - 24, this.stageH - 16);
    return Math.max(88, Math.min(232, Math.floor(bound)));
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
    this.workingBitmap = src !== undefined ? downsampleProfileBitmap(src, 360) : undefined;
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

  private drawCircularMask(): void {
    const w = this.maskCtx.width;
    const h = this.maskCtx.height;
    if (w <= 8 || h <= 8) {
      return;
    }
    this.maskCtx.clearRect(0, 0, w, h);
    const cx = w * 0.5;
    const cy = h * 0.5;
    const diameter = Math.max(88, Math.min(232, Math.floor(Math.min(w - 24, h - 16))));
    const r = diameter * 0.5;

    // Even-odd annular dark mask leaving a crystal-clear circular aperture
    this.maskCtx.save();
    this.maskCtx.beginPath();
    this.maskCtx.rect(0, 0, w, h);
    this.maskCtx.arc(cx, cy, r, 0, Math.PI * 2, true);
    this.maskCtx.fillStyle = this.draggingStage ? 'rgba(14, 13, 11, 0.72)' : 'rgba(14, 13, 11, 0.58)';
    this.maskCtx.fill('evenodd');
    this.maskCtx.restore();

    // Subtle rule-of-thirds reticle inside circle when gesturing
    if (this.draggingStage) {
      this.maskCtx.save();
      this.maskCtx.beginPath();
      this.maskCtx.arc(cx, cy, r, 0, Math.PI * 2);
      this.maskCtx.clip();
      this.maskCtx.strokeStyle = 'rgba(244, 240, 230, 0.36)';
      this.maskCtx.lineWidth = 0.8;
      const step = (r * 2) / 3;
      for (let i = 1; i <= 2; i++) {
        this.maskCtx.beginPath();
        this.maskCtx.moveTo(cx - r + step * i, cy - r);
        this.maskCtx.lineTo(cx - r + step * i, cy + r);
        this.maskCtx.moveTo(cx - r, cy - r + step * i);
        this.maskCtx.lineTo(cx + r, cy - r + step * i);
        this.maskCtx.stroke();
      }
      this.maskCtx.restore();
    }

    // Crisp outer ring
    this.maskCtx.beginPath();
    this.maskCtx.arc(cx, cy, r, 0, Math.PI * 2);
    this.maskCtx.strokeStyle = this.draggingStage ? '#CE6F54' : 'rgba(248, 245, 237, 0.88)';
    this.maskCtx.lineWidth = this.draggingStage ? 2.0 : 1.3;
    this.maskCtx.stroke();
  }

  @Builder
  MiniAvatarCircle(sizeVp: number) {
    Stack({ alignContent: Alignment.Center }) {
      if (this.gradedPixelMap !== undefined) {
        Image(this.gradedPixelMap)
          .width(sizeVp)
          .height(sizeVp)
          .objectFit(ImageFit.Cover)
          .syncLoad(true)
          .scale({ x: this.store.zoom, y: this.store.zoom })
          .rotate({ angle: this.store.rotationQuarterTurns * 90 + this.store.fineAngleDeg })
          .translate({
            x: this.store.panX * (sizeVp * 0.35),
            y: this.store.panY * (sizeVp * 0.35)
          })
      } else if (this.store.sourceUri.length > 0 && !this.store.sourceUri.startsWith('memory://')) {
        Image(this.store.sourceUri)
          .width(sizeVp)
          .height(sizeVp)
          .objectFit(ImageFit.Cover)
          .scale({ x: this.store.zoom, y: this.store.zoom })
          .rotate({ angle: this.store.rotationQuarterTurns * 90 + this.store.fineAngleDeg })
          .translate({
            x: this.store.panX * (sizeVp * 0.35),
            y: this.store.panY * (sizeVp * 0.35)
          })
      } else {
        Text(Array.from(this.previewDisplayName.trim())[0] ?? '书')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(Math.max(10, Math.round(sizeVp * 0.42)))
          .fontColor(this.palette.ink)
      }
    }
    .width(sizeVp)
    .height(sizeVp)
    .borderRadius(sizeVp / 2)
    .clip(true)
    .backgroundColor(this.palette.slot)
    .border({ width: 0.7, color: this.palette.borderRule })
  }

  @Builder
  AvatarInteractiveStage() {
    Column({ space: 0 }) {
      // Top floating darkroom quick action bar
      Row({ space: 8 }) {
        Row({ space: 5 }) {
          SymbolGlyph($r('sys.symbol.picture'))
            .fontSize(14)
            .fontColor(['#F4F0E6'])
          Text(this.store.hasSelectedPhoto() ? '换照片' : '选照片')
            .fontSize(12)
            .fontColor('#F4F0E6')
        }
        .height(32)
        .padding({ left: 11, right: 11 })
        .borderRadius(HARMONY_RADII.capsuleVp)
        .backgroundColor('#332E29')
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.onPickPhoto();
        })

        if (this.qaShowcaseEnabled) {
          Text('模拟样图')
            .fontSize(12)
            .fontColor('#E28A6F')
            .height(32)
            .padding({ left: 11, right: 11 })
            .borderRadius(HARMONY_RADII.capsuleVp)
            .backgroundColor('#332E29')
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.store.selectSourceBitmap(buildXuanSampleBitmap(512, 512));
            })
        }

        Blank()

        Row({ space: 6 }) {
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

          Text('复原')
            .fontSize(12)
            .fontColor('#D6CFC2')
            .height(32)
            .padding({ left: 10, right: 10 })
            .borderRadius(HARMONY_RADII.capsuleVp)
            .backgroundColor('#332E29')
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.store.resetAdjustments();
            })
        }
      }
      .width('100%')
      .padding({ left: 14, right: 14, top: 10, bottom: 6 })

      // Gesture-clean darkroom circular stage (NO outer Scroll!)
      Stack({ alignContent: Alignment.Center }) {
        if (this.gradedPixelMap !== undefined) {
          Image(this.gradedPixelMap)
            .width(this.cropCircleDiameterVp)
            .height(this.cropCircleDiameterVp)
            .objectFit(ImageFit.Cover)
            .syncLoad(true)
            .draggable(false)
            .scale({ x: this.store.zoom, y: this.store.zoom })
            .rotate({ angle: this.store.rotationQuarterTurns * 90 + this.store.fineAngleDeg })
            .translate({
              x: this.store.panX * (this.cropCircleDiameterVp * 0.35),
              y: this.store.panY * (this.cropCircleDiameterVp * 0.35)
            })
        } else if (this.store.sourceUri.length > 0 && !this.store.sourceUri.startsWith('memory://')) {
          Image(this.store.sourceUri)
            .width(this.cropCircleDiameterVp)
            .height(this.cropCircleDiameterVp)
            .objectFit(ImageFit.Cover)
            .draggable(false)
            .scale({ x: this.store.zoom, y: this.store.zoom })
            .rotate({ angle: this.store.rotationQuarterTurns * 90 + this.store.fineAngleDeg })
            .translate({
              x: this.store.panX * (this.cropCircleDiameterVp * 0.35),
              y: this.store.panY * (this.cropCircleDiameterVp * 0.35)
            })
        } else {
          Column({ space: 8 }) {
            SymbolGlyph($r('sys.symbol.picture'))
              .fontSize(28)
              .fontColor(['#A8A093'])
            Text('选择一张照片作为头像')
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(15)
              .fontColor('#DFD8CB')
            Text('支持单指拖动、双指缩放与双击复原')
              .fontSize(11)
              .fontColor('#91897D')
          }
          .justifyContent(FlexAlign.Center)
          .onClick(() => {
            this.onPickPhoto();
          })
        }

        Canvas(this.maskCtx)
          .width('100%')
          .height('100%')
          .hitTestBehavior(HitTestMode.None)
          .onReady(() => {
            this.drawCircularMask();
          })
          .onAreaChange(() => {
            this.drawCircularMask();
          })
      }
      .width('100%')
      .layoutWeight(1)
      .constraintSize({ minHeight: 128 })
      .clip(true)
      .onAreaChange((_oldArea: Area, newArea: Area) => {
        const w = Number(newArea.width);
        const h = Number(newArea.height);
        if (Number.isFinite(w) && Number.isFinite(h) && w > 40 && h > 40) {
          this.stageW = w;
          this.stageH = h;
          this.drawCircularMask();
          setTimeout(() => {
            this.drawCircularMask();
          }, 16);
        }
      })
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
              this.draggingStage = true;
              this.panStartX = this.store.panX;
              this.panStartY = this.store.panY;
              this.drawCircularMask();
            })
            .onActionUpdate((e: GestureEvent) => {
              const denom = Math.max(80, this.cropCircleDiameterVp * 0.45);
              this.store.setPan(
                this.panStartX + e.offsetX / denom,
                this.panStartY + e.offsetY / denom
              );
            })
            .onActionEnd(() => {
              this.draggingStage = false;
              this.drawCircularMask();
            })
            .onActionCancel(() => {
              this.draggingStage = false;
              this.drawCircularMask();
            }),
          PinchGesture()
            .onActionStart(() => {
              this.draggingStage = true;
              this.pinchStartZoom = this.store.zoom;
              this.drawCircularMask();
            })
            .onActionUpdate((e: GestureEvent) => {
              this.store.setZoom(this.pinchStartZoom * e.scale);
            })
            .onActionEnd(() => {
              this.draggingStage = false;
              this.drawCircularMask();
            })
            .onActionCancel(() => {
              this.draggingStage = false;
              this.drawCircularMask();
            })
        )
      )

      // Sleek multi-size live preview strip tucked cleanly at stage foot
      Row({ space: 10 }) {
        this.MiniAvatarCircle(40)
        Column({ space: 2 }) {
          Row({ space: 6 }) {
            Text(this.previewDisplayName)
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(15)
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
            .fontColor('#9E968A')
        }
        .alignItems(HorizontalAlign.Start)
        .layoutWeight(1)

        Row({ space: 6 }) {
          this.MiniAvatarCircle(28)
          this.MiniAvatarCircle(20)
        }
        .alignItems(VerticalAlign.Center)
      }
      .width('100%')
      .padding({ left: 14, right: 14, top: 8, bottom: 10 })
      .backgroundColor('#211F1B')
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#171613')
  }

  @Builder
  AvatarControlDeck() {
    Column({ space: 12 }) {
      HdsSegmentControl({
        options: AVATAR_DECK_TABS,
        selectedId: this.activeDeckTab,
        isDark: this.isDark,
        onSelect: (id: string) => {
          this.activeDeckTab = id === 'tone' ? 'tone' : 'frame';
        }
      })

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
            Text('微调').fontSize(13).fontColor(this.palette.inkSecond).width(40)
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
            }, (opt: ProfileToneOption) => `av_tone_${opt.id}`)
          }
          .width('100%')
        }
        .width('100%')
      }

      if (this.store.errorMessage.length > 0) {
        Text(this.store.errorMessage).fontSize(12).fontColor(this.palette.seal).width('100%')
      } else if (this.store.statusCopy.length > 0) {
        Text(this.store.statusCopy).fontSize(12).fontColor(this.palette.inkSecond).width('100%')
      }

      Button(
        this.store.savePhase === 'waiting_network'
          ? '继续保存头像'
          : this.store.isSaving()
            ? '正在保存…'
            : '保存头像'
      )
        .type(ButtonType.Capsule)
        .backgroundColor(this.palette.seal)
        .fontColor(this.palette.onSeal)
        .fontSize(15)
        .fontWeight(FontWeight.Medium)
        .width('100%')
        .height(44)
        .enabled(!this.store.isSaving())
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
      if (this.useSideBySideCropper) {
        Row({ space: 0 }) {
          Column() {
            this.AvatarInteractiveStage()
          }
          .layoutWeight(56)
          .height('100%')

          Column() {
            this.AvatarControlDeck()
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
            this.AvatarInteractiveStage()
          }
          .width('100%')
          .layoutWeight(1)

          this.AvatarControlDeck()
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
