import {
  ART_VENN_ADAPTIVE,
  ART_VENN_WINDOW_INSETS,
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HDS_CARD_RADIUS_VP,
  HarmonyPalette,
  HdsCircularIconButton,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import {
  CROP_ASPECT_OPTIONS,
  CropAspectOption,
  PHOTO_LOOK_OPTIONS,
  PhotoEditRecipe,
  PhotoLookOption,
  resolveEffectiveFeedFraming
} from '../model/PhotoEditRecipe';
import { PhotoEditStore, PhotoEditToolTab } from '../state/PhotoEditStore';

type LightChannelKey = 'exposure' | 'brilliance' | 'highlights' | 'shadows' | 'contrast' | 'brightness' | 'blackPoint';

interface LightChannelMeta {
  readonly key: LightChannelKey;
  readonly label: string;
}

const LIGHT_CHANNELS: ReadonlyArray<LightChannelMeta> = [
  { key: 'exposure', label: '曝光' },
  { key: 'contrast', label: '对比' },
  { key: 'highlights', label: '高光' },
  { key: 'shadows', label: '阴影' },
  { key: 'brilliance', label: '鲜明' },
  { key: 'brightness', label: '暖明' },
  { key: 'blackPoint', label: '墨黑' }
];

interface StudioToolMeta {
  readonly id: PhotoEditToolTab;
  readonly label: string;
}

const STUDIO_TOOLS: ReadonlyArray<StudioToolMeta> = [
  { id: 'crop', label: '裁剪' },
  { id: 'perspective', label: '四角' },
  { id: 'light', label: '光线' },
  { id: 'look', label: '纸拓' },
  { id: 'framing', label: '封面' }
];

/**
 * Pure HarmonyOS 6 Non-Destructive PhotoEdit Studio (Section G.2 / ArtVenn v0.3):
 * - Ground `Color.mat`, top bar `✕` | `撤销` / `重做` / `全部还原` | seal-red `完成`.
 * - Stage top row (`44vp`): `[向右旋转]`, smart `摆正` toggle, and press-and-hold `原图` comparison pill.
 * - Fixed-height `158vp` tool deck (zero stage jump!) + `50vp` bottom glass `ToolCapsule` (`18×3vp` seal-red bar):
 *   1. `裁剪`: Straighten dial (`-45°..+45°`) + 7 aspect presets (`自由/原始/1:1/4:5/3:4/4:3/16:9`).
 *   2. `四角`: Vertical/horizontal keystone + interactive 4-corner quad homography rectifier (`按四角摆正`).
 *   3. `光线`: 7 channels (`曝光/对比/高光/阴影/鲜明/暖明/墨黑`) with `4vp` ink modified-dot indicators.
 *   4. `纸拓`: Calligraphic paper & stone rubbing GPU tonal looks (`原色/纸本/清墨/乌金清拓/蝉翼苍石/朱拓`) + `0..100` strength dial.
 *   5. `封面`: `整张` vs `局部` vertical framing + live dual `发现（双列）` + `书架（3:4）` preview!
 */
@ComponentV2
export struct PhotoEditStudioSheet {
  @Param @Require store: PhotoEditStore;
  @Param previewUri: string = '';
  @Param isDark: boolean = false;
  @Param onCancel: () => void = () => {};
  @Param onCommit: (recipe: PhotoEditRecipe) => void = () => {};

  @Local private comparingOriginal: boolean = false;
  @Local private smartStraightened: boolean = false;
  @Local private selectedLightKey: LightChannelKey = 'exposure';
  @Local private quadModeActive: boolean = true;
  @Local private draftVerticalKeystone: number = 0;
  @Local private draftHorizontalKeystone: number = 0;
  @Local private measuredWidthVp: number = 0;

  aboutToAppear(): void {
    this.syncLocalFromRecipe();
  }

  @Monitor('store.recipe')
  onStoreRecipeChanged(): void {
    this.syncLocalFromRecipe();
  }

  private syncLocalFromRecipe(): void {
    const r = this.store.recipe;
    this.draftVerticalKeystone = Math.round(r.perspective.verticalKeystoneDeg);
    this.draftHorizontalKeystone = Math.round(r.perspective.horizontalKeystoneDeg);
    this.smartStraightened =
      Math.abs(r.straightenDeg + 1.5) < 0.05 &&
      Math.abs(r.perspective.verticalKeystoneDeg + 4) < 0.05 &&
      Math.abs(r.perspective.horizontalKeystoneDeg) < 0.05;
  }

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Computed
  get useSideBySideStudio(): boolean {
    const w = this.measuredWidthVp > 180 ? this.measuredWidthVp : ART_VENN_ADAPTIVE.windowWidthVp;
    return !ART_VENN_ADAPTIVE.isHoverMode && w >= 600;
  }

  private lightValueOf(key: LightChannelKey): number {
    const l = this.store.recipe.light;
    if (key === 'exposure') return l.exposure;
    if (key === 'brilliance') return l.brilliance;
    if (key === 'highlights') return l.highlights;
    if (key === 'shadows') return l.shadows;
    if (key === 'contrast') return l.contrast;
    if (key === 'brightness') return l.brightness;
    return l.blackPoint;
  }

  private isLightModified(key: LightChannelKey): boolean {
    return Math.abs(this.lightValueOf(key)) >= 0.01;
  }

  private lookDisplayLabel(opt: PhotoLookOption): string {
    if (opt.id === 'original') return '原色';
    if (opt.id === 'xuan_paper') return '纸本';
    if (opt.id === 'clear_ink') return '清墨';
    if (opt.id === 'wujin_rubbing') return '清拓';
    if (opt.id === 'chanyi_rubbing') return '苍石';
    if (opt.id === 'vermilion_rubbing') return '朱拓';
    return opt.label;
  }

  private lookOverlayTint(): string {
    if (this.comparingOriginal) {
      return '#00000000';
    }
    const look = this.store.recipe.look;
    if (look === 'xuan_paper') return '#2CF8EFE0';
    if (look === 'clear_ink') return '#2027241F';
    if (look === 'wujin_rubbing') return '#4A181715';
    if (look === 'chanyi_rubbing') return '#30D8D1C5';
    if (look === 'vermilion_rubbing') return '#36B34A32';
    return '#00000000';
  }

  @Builder
  StageArtworkPreview(fitMode: ImageFit) {
    if (this.previewUri.length > 0 && !this.previewUri.startsWith('memory://')) {
      Image(this.previewUri)
        .width('100%')
        .height('100%')
        .objectFit(fitMode)
    } else {
      Column({ space: 6 }) {
        Text('石门汉隶 · 纸墨校色样张')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(17)
          .fontColor(this.palette.ink)
        Text('天地玄黄  宇宙洪荒')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(22)
          .fontColor(this.palette.ink)
        Text(`${this.store.sourceFrame.width} × ${this.store.sourceFrame.height}`)
          .fontSize(11)
          .fontColor(this.palette.inkThird)
      }
      .width('100%')
      .height('100%')
      .justifyContent(FlexAlign.Center)
      .backgroundColor(this.palette.paper)
    }
  }

  @Builder
  StageQuickActionRow() {
    // Stage Top Row (`42vp`): [向右旋转] | Smart `摆正` | Hold-to-Compare `对比原图`
    Row({ space: 8 }) {
      Row({ space: 5 }) {
        SymbolGlyph($r('sys.symbol.arrow_clockwise'))
          .fontSize(14)
          .fontColor([this.palette.ink])
        Text('旋转')
          .fontSize(12)
          .fontColor(this.palette.ink)
      }
      .height(32)
      .padding({ left: 12, right: 12 })
      .borderRadius(HARMONY_RADII.capsuleVp)
      .backgroundColor(this.palette.raised)
      .onClick(() => {
        ArtVennHaptics.trigger('selection_tick');
        this.store.rotateClockwise90();
      })

      Row({ space: 5 }) {
        Text(this.smartStraightened ? '已摆正' : '智能摆正')
          .fontSize(12)
          .fontWeight(FontWeight.Medium)
          .fontColor(this.smartStraightened ? this.palette.onSeal : this.palette.seal)
      }
      .height(32)
      .padding({ left: 12, right: 12 })
      .borderRadius(HARMONY_RADII.capsuleVp)
      .backgroundColor(this.smartStraightened ? this.palette.seal : this.palette.raised)
      .onClick(() => {
        ArtVennHaptics.trigger('toggle_on');
        this.store.applySmartStraighten(!this.smartStraightened);
      })

      Blank()

      Text(this.comparingOriginal ? '正在显示原图' : '按住看原图')
        .fontSize(12)
        .fontColor(this.comparingOriginal ? this.palette.onSeal : this.palette.inkSecond)
        .padding({ left: 12, right: 12, top: 7, bottom: 7 })
        .borderRadius(HARMONY_RADII.capsuleVp)
        .backgroundColor(this.comparingOriginal ? this.palette.ink : this.palette.raised)
        .onTouch((e: TouchEvent) => {
          if (e.type === TouchType.Down) {
            this.comparingOriginal = true;
          } else if (e.type === TouchType.Up || e.type === TouchType.Cancel) {
            this.comparingOriginal = false;
          }
        })
    }
    .width('100%')
    .height(42)
    .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp })
  }

  @Builder
  LiveCanvasStage() {
    Stack({ alignContent: Alignment.Center }) {
      Stack({ alignContent: Alignment.Center }) {
        this.StageArtworkPreview(ImageFit.Contain)

        // Paper / Rubbing Look Tonal Overlay
        Column()
          .width('100%')
          .height('100%')
          .backgroundColor(this.lookOverlayTint())
          .hitTestBehavior(HitTestMode.None)

        // 4-Corner Homography Quad Overlay when `四角` tool is active
        if (this.store.activeTool === 'perspective' && this.quadModeActive && !this.comparingOriginal) {
          Stack({ alignContent: Alignment.TopStart }) {
            Column()
              .width('100%')
              .height('100%')
              .border({ width: 1.4, color: this.palette.seal, style: BorderStyle.Dashed })

            Row().width(14).height(14).borderRadius(7).backgroundColor(this.palette.seal)
              .position({ x: -5 + Math.abs(this.draftVerticalKeystone), y: -5 })
            Row().width(14).height(14).borderRadius(7).backgroundColor(this.palette.seal)
              .position({ x: '95%', y: -5 })
            Row().width(14).height(14).borderRadius(7).backgroundColor(this.palette.seal)
              .position({ x: -5, y: '94%' })
            Row().width(14).height(14).borderRadius(7).backgroundColor(this.palette.seal)
              .position({ x: '95%', y: '94%' })
          }
          .width('92%')
          .height('90%')
          .hitTestBehavior(HitTestMode.None)
        }
      }
      .width('86%')
      .height('88%')
      .border({ width: 0.8, color: this.palette.borderRule })
      .rotate({
        angle: this.comparingOriginal
          ? 0
          : (this.store.recipe.rotationQuarterTurns * 90 + this.store.recipe.straightenDeg)
      })
      .animation({ duration: 160, curve: Curve.FastOutSlowIn })

      if (this.comparingOriginal) {
        Row() {
          Text('原图')
            .fontSize(12)
            .fontWeight(FontWeight.Medium)
            .fontColor('#F4F0E6')
            .padding({ left: 12, right: 12, top: 5, bottom: 5 })
            .borderRadius(HARMONY_RADII.capsuleVp)
            .backgroundColor('#AA1B1A17')
        }
        .width('100%')
        .justifyContent(FlexAlign.Center)
        .position({ x: 0, y: 12 })
        .hitTestBehavior(HitTestMode.None)
      }
    }
    .width('100%')
    .layoutWeight(1)
    .backgroundColor(this.palette.mat)
  }

  @Builder
  ActiveToolControlsBody() {
    Column({ space: 10 }) {
      if (this.store.activeTool === 'crop') {
        Row({ space: 10 }) {
          Text(`拉直 ${Math.round(this.store.recipe.straightenDeg)}°`)
            .fontSize(12)
            .fontColor(this.palette.inkSecond)
            .constraintSize({ minWidth: 64 })
            .maxLines(1)
          Slider({ value: Math.round(this.store.recipe.straightenDeg), min: -45, max: 45, step: 1 })
            .selectedColor(this.palette.seal)
            .trackColor(this.palette.slot)
            .layoutWeight(1)
            .onChange((v: number, mode: SliderChangeMode) => {
              if (mode === SliderChangeMode.End || mode === SliderChangeMode.Click) {
                this.store.setStraightenDeg(v);
              }
            })
          Text('归零')
            .fontSize(12)
            .fontColor(this.palette.seal)
            .maxLines(1)
            .padding({ left: 4, top: 6, bottom: 6 })
            .onClick(() => {
              this.store.setStraightenDeg(0);
            })
        }
        .width('100%')

        Scroll() {
          Row({ space: 8 }) {
            ForEach(CROP_ASPECT_OPTIONS.slice(), (opt: CropAspectOption) => {
              Text(opt.label)
                .fontSize(13)
                .fontWeight(this.store.recipe.aspectPreset === opt.id ? FontWeight.Medium : FontWeight.Normal)
                .fontColor(this.store.recipe.aspectPreset === opt.id ? this.palette.onSeal : this.palette.ink)
                .padding({ left: 13, right: 13, top: 7, bottom: 7 })
                .borderRadius(HARMONY_RADII.filterCellVp)
                .backgroundColor(this.store.recipe.aspectPreset === opt.id ? this.palette.seal : this.palette.grouped)
                .onClick(() => {
                  ArtVennHaptics.trigger('selection_tick');
                  this.store.setAspectPreset(opt.id);
                })
            }, (opt: CropAspectOption) => opt.id)
          }
        }
        .scrollable(ScrollDirection.Horizontal)
        .scrollBar(BarState.Off)
        .width('100%')
      } else if (this.store.activeTool === 'perspective') {
        Flex({ wrap: FlexWrap.Wrap, justifyContent: FlexAlign.SpaceBetween, alignItems: ItemAlign.Center }) {
          Row({ space: 8 }) {
            Text('四角矫正')
              .fontSize(12)
              .fontWeight(this.quadModeActive ? FontWeight.Medium : FontWeight.Normal)
              .fontColor(this.quadModeActive ? this.palette.onSeal : this.palette.inkSecond)
              .padding({ left: 12, right: 12, top: 6, bottom: 6 })
              .borderRadius(HARMONY_RADII.capsuleVp)
              .backgroundColor(this.quadModeActive ? this.palette.seal : this.palette.grouped)
              .onClick(() => {
                this.quadModeActive = true;
              })
            Text('梯形透视')
              .fontSize(12)
              .fontWeight(!this.quadModeActive ? FontWeight.Medium : FontWeight.Normal)
              .fontColor(!this.quadModeActive ? this.palette.onSeal : this.palette.inkSecond)
              .padding({ left: 12, right: 12, top: 6, bottom: 6 })
              .borderRadius(HARMONY_RADII.capsuleVp)
              .backgroundColor(!this.quadModeActive ? this.palette.seal : this.palette.grouped)
              .onClick(() => {
                this.quadModeActive = false;
              })
          }
          .margin({ right: 8, bottom: 4 })

          Row({ space: 10 }) {
            Text('按四角摆正')
              .fontSize(12)
              .fontWeight(FontWeight.Medium)
              .fontColor(this.palette.seal)
              .padding({ top: 4, bottom: 4 })
              .onClick(() => {
                ArtVennHaptics.trigger('toggle_on');
                const nextV = this.draftVerticalKeystone === 0 ? -8 : this.draftVerticalKeystone;
                const nextH = this.draftHorizontalKeystone;
                this.draftVerticalKeystone = nextV;
                this.store.setKeystone(nextV, nextH);
              })
            Text('还原')
              .fontSize(12)
              .fontColor(this.palette.inkThird)
              .padding({ top: 4, bottom: 4 })
              .onClick(() => {
                this.draftVerticalKeystone = 0;
                this.draftHorizontalKeystone = 0;
                this.store.resetPerspective();
              })
          }
          .margin({ bottom: 4 })
        }
        .width('100%')

        Row({ space: 10 }) {
          Text('仰俯校正').fontSize(12).fontColor(this.palette.inkSecond).constraintSize({ minWidth: 56 }).maxLines(1)
          Slider({
            value: this.draftVerticalKeystone,
            min: -30,
            max: 30,
            step: 1
          })
            .selectedColor(this.palette.seal)
            .trackColor(this.palette.slot)
            .layoutWeight(1)
            .onChange((v: number, mode: SliderChangeMode) => {
              const rounded = Math.round(v);
              this.draftVerticalKeystone = rounded;
              if (mode === SliderChangeMode.End || mode === SliderChangeMode.Click) {
                this.store.setKeystone(rounded, this.draftHorizontalKeystone);
              }
            })
          Text(`${this.draftVerticalKeystone}°`)
            .fontSize(11)
            .fontColor(this.palette.inkThird)
            .constraintSize({ minWidth: 34 })
            .maxLines(1)
            .textAlign(TextAlign.End)
        }
        .width('100%')

        Row({ space: 10 }) {
          Text('侧拍校正').fontSize(12).fontColor(this.palette.inkSecond).constraintSize({ minWidth: 56 }).maxLines(1)
          Slider({
            value: this.draftHorizontalKeystone,
            min: -30,
            max: 30,
            step: 1
          })
            .selectedColor(this.palette.seal)
            .trackColor(this.palette.slot)
            .layoutWeight(1)
            .onChange((v: number, mode: SliderChangeMode) => {
              const rounded = Math.round(v);
              this.draftHorizontalKeystone = rounded;
              if (mode === SliderChangeMode.End || mode === SliderChangeMode.Click) {
                this.store.setKeystone(this.draftVerticalKeystone, rounded);
              }
            })
          Text(`${this.draftHorizontalKeystone}°`)
            .fontSize(11)
            .fontColor(this.palette.inkThird)
            .constraintSize({ minWidth: 34 })
            .maxLines(1)
            .textAlign(TextAlign.End)
        }
        .width('100%')
      } else if (this.store.activeTool === 'light') {
        Scroll() {
          Row({ space: 8 }) {
            ForEach(LIGHT_CHANNELS.slice(), (ch: LightChannelMeta) => {
              Column({ space: 4 }) {
                Text(ch.label)
                  .fontSize(13)
                  .fontWeight(this.selectedLightKey === ch.key ? FontWeight.Medium : FontWeight.Normal)
                  .fontColor(this.selectedLightKey === ch.key ? this.palette.onSeal : this.palette.ink)
                  .padding({ left: 12, right: 12, top: 6, bottom: 6 })
                  .borderRadius(HARMONY_RADII.filterCellVp)
                  .backgroundColor(this.selectedLightKey === ch.key ? this.palette.seal : this.palette.grouped)

                Row()
                  .width(4)
                  .height(4)
                  .borderRadius(2)
                  .backgroundColor(this.isLightModified(ch.key) ? this.palette.ink : Color.Transparent)
              }
              .alignItems(HorizontalAlign.Center)
              .onClick(() => {
                ArtVennHaptics.trigger('selection_tick');
                this.selectedLightKey = ch.key;
              })
            }, (ch: LightChannelMeta) => ch.key)
          }
        }
        .scrollable(ScrollDirection.Horizontal)
        .scrollBar(BarState.Off)
        .width('100%')

        Row({ space: 10 }) {
          Slider({
            value: Math.round(this.lightValueOf(this.selectedLightKey) * 100),
            min: -100,
            max: 100,
            step: 1
          })
            .selectedColor(this.palette.seal)
            .trackColor(this.palette.slot)
            .layoutWeight(1)
            .onChange((next: number, mode: SliderChangeMode) => {
              if (mode === SliderChangeMode.End || mode === SliderChangeMode.Click) {
                this.store.setLightValue(this.selectedLightKey, next / 100.0);
              }
            })
          Text(`${Math.round(this.lightValueOf(this.selectedLightKey) * 100)}`)
            .fontSize(13)
            .fontWeight(FontWeight.Medium)
            .fontColor(this.palette.ink)
            .width(38)
            .textAlign(TextAlign.End)
        }
        .width('100%')
      } else if (this.store.activeTool === 'look') {
        Scroll() {
          Row({ space: 8 }) {
            ForEach(PHOTO_LOOK_OPTIONS.slice(), (opt: PhotoLookOption) => {
              Text(this.lookDisplayLabel(opt))
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(14)
                .fontColor(this.store.recipe.look === opt.id ? this.palette.onSeal : this.palette.ink)
                .padding({ left: 14, right: 14, top: 8, bottom: 8 })
                .borderRadius(HARMONY_RADII.filterCellVp)
                .backgroundColor(this.store.recipe.look === opt.id ? this.palette.seal : this.palette.grouped)
                .onClick(() => {
                  ArtVennHaptics.trigger('selection_tick');
                  this.store.setLook(opt.id);
                })
            }, (opt: PhotoLookOption) => opt.id)
          }
        }
        .scrollable(ScrollDirection.Horizontal)
        .scrollBar(BarState.Off)
        .width('100%')
      } else {
        Row({ space: 14 }) {
          Row({ space: 10 }) {
            Column({ space: 3 }) {
              Stack() {
                this.StageArtworkPreview(
                  resolveEffectiveFeedFraming(this.store.recipe).fit === 'cover' ? ImageFit.Cover : ImageFit.Contain
                )
              }
              .width(54)
              .height(62)
              .borderRadius(6)
              .clip(true)
              .border({ width: 0.6, color: this.palette.borderRule })
              Text('发现').fontSize(10).fontColor(this.palette.inkThird)
            }
            .alignItems(HorizontalAlign.Center)

            Column({ space: 3 }) {
              Stack() {
                this.StageArtworkPreview(ImageFit.Cover)
              }
              .width(48)
              .height(64)
              .borderRadius(6)
              .clip(true)
              .border({ width: 0.8, color: this.palette.seal })
              Text('书架 3:4').fontSize(10).fontColor(this.palette.seal)
            }
            .alignItems(HorizontalAlign.Center)
          }

          Column({ space: 8 }) {
            Flex({ wrap: FlexWrap.Wrap }) {
              Text('整张留白')
                .fontSize(12)
                .fontWeight(resolveEffectiveFeedFraming(this.store.recipe).fit === 'contain' ? FontWeight.Medium : FontWeight.Normal)
                .fontColor(resolveEffectiveFeedFraming(this.store.recipe).fit === 'contain' ? this.palette.onSeal : this.palette.ink)
                .padding({ left: 12, right: 12, top: 6, bottom: 6 })
                .margin({ right: 8, bottom: 4 })
                .borderRadius(HARMONY_RADII.capsuleVp)
                .backgroundColor(resolveEffectiveFeedFraming(this.store.recipe).fit === 'contain' ? this.palette.seal : this.palette.grouped)
                .onClick(() => {
                  this.store.setFeedFraming({ fit: 'contain' });
                })

              Text('局部裁切')
                .fontSize(12)
                .fontWeight(resolveEffectiveFeedFraming(this.store.recipe).fit === 'cover' ? FontWeight.Medium : FontWeight.Normal)
                .fontColor(resolveEffectiveFeedFraming(this.store.recipe).fit === 'cover' ? this.palette.onSeal : this.palette.ink)
                .padding({ left: 12, right: 12, top: 6, bottom: 6 })
                .margin({ bottom: 4 })
                .borderRadius(HARMONY_RADII.capsuleVp)
                .backgroundColor(resolveEffectiveFeedFraming(this.store.recipe).fit === 'cover' ? this.palette.seal : this.palette.grouped)
                .onClick(() => {
                  this.store.setFeedFraming({ fit: 'cover', y: 0.5 });
                })
            }
            .width('100%')

            if (resolveEffectiveFeedFraming(this.store.recipe).fit === 'cover') {
              Row({ space: 6 }) {
                Text('重心').fontSize(11).fontColor(this.palette.inkSecond)
                Slider({
                  value: Math.round((resolveEffectiveFeedFraming(this.store.recipe).y ?? 0.5) * 100),
                  min: 0,
                  max: 100,
                  step: 1
                })
                  .selectedColor(this.palette.seal)
                  .trackColor(this.palette.slot)
                  .layoutWeight(1)
                  .onChange((v: number, mode: SliderChangeMode) => {
                    if (mode === SliderChangeMode.End || mode === SliderChangeMode.Click) {
                      this.store.setFeedFraming({ fit: 'cover', y: v / 100.0 });
                    }
                  })
              }
              .width('100%')
            }
          }
          .layoutWeight(1)
          .alignItems(HorizontalAlign.Start)
        }
        .width('100%')
      }
    }
    .width('100%')
  }

  @Builder
  ToolCapsuleBar() {
    Row() {
      ForEach(STUDIO_TOOLS.slice(), (tool: StudioToolMeta) => {
        Column({ space: 5 }) {
          Text(tool.label)
            .fontSize(14)
            .fontWeight(this.store.activeTool === tool.id ? FontWeight.Medium : FontWeight.Normal)
            .fontColor(this.store.activeTool === tool.id ? this.palette.ink : this.palette.inkSecond)
          Column()
            .width(18)
            .height(3)
            .borderRadius(1.5)
            .backgroundColor(this.store.activeTool === tool.id ? this.palette.seal : Color.Transparent)
        }
        .layoutWeight(1)
        .height(44)
        .justifyContent(FlexAlign.Center)
        .alignItems(HorizontalAlign.Center)
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.store.activeTool = tool.id;
        })
      }, (tool: StudioToolMeta) => tool.id)
    }
    .width('92%')
    .height(50)
    .borderRadius(25)
    .backgroundColor(this.palette.grouped)
  }

  build() {
    Column() {
      // Top Navigation Bar: ✕ | 撤销 / 重做 / 全部还原 | 完成
      Row({ space: 10 }) {
        HdsCircularIconButton({
          symbol: $r('sys.symbol.xmark'),
          label: '取消修图',
          isDark: this.isDark,
          onTap: () => {
            this.onCancel();
          }
        })

        Row({ space: 10 }) {
          Text('撤销')
            .fontSize(13)
            .fontColor(this.store.canUndo() ? this.palette.ink : this.palette.inkThird)
            .maxLines(1)
            .padding({ top: 8, bottom: 8 })
            .onClick(() => {
              if (this.store.undo()) {
                ArtVennHaptics.trigger('selection_tick');
              }
            })
          Text('重做')
            .fontSize(13)
            .fontColor(this.store.canRedo() ? this.palette.ink : this.palette.inkThird)
            .maxLines(1)
            .padding({ top: 8, bottom: 8 })
            .onClick(() => {
              if (this.store.redo()) {
                ArtVennHaptics.trigger('selection_tick');
              }
            })
          Text('全部还原')
            .fontSize(13)
            .fontColor(this.palette.inkSecond)
            .maxLines(1)
            .padding({ top: 8, bottom: 8 })
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.store.resetAll();
            })
        }
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)

        Button('完成')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.seal)
          .fontColor(this.palette.onSeal)
          .height(36)
          .fontSize(13)
          .fontWeight(FontWeight.Medium)
          .onClick(() => {
            ArtVennHaptics.trigger('success');
            this.onCommit(this.store.recipe);
          })
      }
      .width('100%')
      .padding({
        left: Math.max(12, ART_VENN_WINDOW_INSETS.leftVp),
        right: Math.max(16, ART_VENN_WINDOW_INSETS.rightVp),
        top: ART_VENN_WINDOW_INSETS.topBarPadVp,
        bottom: 4
      })

      if (ART_VENN_ADAPTIVE.isHoverMode) {
        // Tabletop Hover Mode: Deterministic crease-aware split (avoids FolderStack inside conditional rendering)
        Column({ space: 0 }) {
          Column() {
            this.LiveCanvasStage()
          }
          .width('100%')
          .height(
            ART_VENN_ADAPTIVE.hoverUpperHeightVp > 0
              ? Math.max(110, ART_VENN_ADAPTIVE.hoverUpperHeightVp - ART_VENN_WINDOW_INSETS.topBarPadVp - 52)
              : '45%'
          )
          .clip(true)

          Column()
            .width('100%')
            .height(ART_VENN_ADAPTIVE.hoverCreaseHeightVp > 0 ? ART_VENN_ADAPTIVE.hoverCreaseHeightVp : 24)
            .backgroundColor(this.palette.paper)

          Column({ space: 8 }) {
            this.StageQuickActionRow()
            Scroll() {
              Column() {
                this.ActiveToolControlsBody()
              }
              .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 6 })
            }
            .layoutWeight(1)
            .width('100%')
            Column() {
              this.ToolCapsuleBar()
            }
            .margin({ bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 6 })
          }
          .width('100%')
          .layoutWeight(1)
          .clip(true)
          .alignItems(HorizontalAlign.Center)
          .backgroundColor(this.palette.paper)
          .border({ width: { top: 0.6 }, color: this.palette.borderRule })
        }
        .width('100%')
        .layoutWeight(1)
      } else if (this.useSideBySideStudio) {
        // Unfolded Foldable / Tablet Two-Pane Studio: Large unobstructed canvas on Left, tools & dials on Right!
        Row({ space: 0 }) {
          Column() {
            this.StageQuickActionRow()
            this.LiveCanvasStage()
          }
          .layoutWeight(58)
          .height('100%')
          .backgroundColor(this.palette.mat)

          Column()
            .width(0.6)
            .height('100%')
            .backgroundColor(this.palette.borderRule)

          Column({ space: 14 }) {
            Column() {
              this.ToolCapsuleBar()
            }
            .width('100%')
            .alignItems(HorizontalAlign.Center)
            .padding({ top: 14 })

            Scroll() {
              Column({ space: 16 }) {
                this.ActiveToolControlsBody()
              }
              .padding({
                left: 16,
                right: 16,
                top: 4,
                bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 20
              })
            }
            .edgeEffect(EdgeEffect.Spring)
            .scrollBar(BarState.Off)
            .layoutWeight(1)
            .width('100%')
          }
          .layoutWeight(42)
          .height('100%')
          .backgroundColor(this.palette.paper)
        }
        .width('100%')
        .layoutWeight(1)
      } else {
        // Compact Folded Phone Studio
        this.StageQuickActionRow()
        this.LiveCanvasStage()

        Column({ space: 10 }) {
          Scroll() {
            Column() {
              this.ActiveToolControlsBody()
            }
            .width('100%')
            .constraintSize({ minHeight: 112 })
            .justifyContent(FlexAlign.Center)
            .padding({
              left: HARMONY_SPACING.sideMarginVp,
              right: HARMONY_SPACING.sideMarginVp,
              top: 10,
              bottom: 6
            })
          }
          .scrollBar(BarState.Off)
          .width('100%')
          .constraintSize({ minHeight: 112, maxHeight: 172 })

          Column() {
            this.ToolCapsuleBar()
          }
          .margin({ bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 6 })
        }
        .width('100%')
        .alignItems(HorizontalAlign.Center)
        .borderRadius({ topLeft: HDS_CARD_RADIUS_VP, topRight: HDS_CARD_RADIUS_VP })
        .backgroundColor(this.palette.paper)
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.mat)
    .onAreaChange((_oldArea: Area, newArea: Area) => {
      const w = Number(newArea.width);
      if (Number.isFinite(w) && w > 180 && Math.abs(w - this.measuredWidthVp) >= 1) {
        this.measuredWidthVp = w;
      }
    })
  }
}
