import {
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HarmonyPalette,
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

interface ToolTabItem {
  readonly id: PhotoEditToolTab;
  readonly label: string;
}

const STUDIO_TABS: ToolTabItem[] = [
  { id: 'crop', label: '裁剪' },
  { id: 'perspective', label: '透视' },
  { id: 'light', label: '光影' },
  { id: 'look', label: '纸拓' },
  { id: 'framing', label: '呈现' }
];

/**
 * Pure native HarmonyOS 6 PhotoEdit Studio sheet (`mat` ground `#EFEADF`/`#1B1A17`):
 * - 4-corner free & ratio crop + 90° rotation + fine straighten
 * - 4-point keystone perspective correction (`透视矫正`)
 * - 7 lighting controls (exposure, brilliance, highlights, shadows, contrast, brightness, black point)
 * - 6 calligraphic paper & stele rubbing looks (`原图 / 素宣 / 清墨 / 乌金拓 / 蝉翼拓 / 朱拓`)
 * - `#341` feed framing (`完整留白` / `裁切填充` + vertical `y`) & independent cover crop
 */
@ComponentV2
export struct PhotoEditStudioSheet {
  @Param @Require store: PhotoEditStore;
  @Param previewUri: string = '';
  @Param isDark: boolean = false;
  @Param onCancel: () => void = () => {};
  @Param onCommit: (recipe: PhotoEditRecipe) => void = () => {};

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  private lookOverlayTint(): string {
    const look = this.store.recipe.look;
    if (look === 'xuan_paper') return '#22F4EBD6';
    if (look === 'clear_ink') return '#1A27241F';
    if (look === 'wujin_rubbing') return '#441B1A17';
    if (look === 'chanyi_rubbing') return '#28EAE4D8';
    if (look === 'vermilion_rubbing') return '#33B34A32';
    return '#00000000';
  }

  @Builder
  LightSliderRow(
    label: string,
    key: 'exposure' | 'brilliance' | 'highlights' | 'shadows' | 'contrast' | 'brightness' | 'blackPoint',
    val: number
  ) {
    Row({ space: 10 }) {
      Text(label)
        .fontSize(12)
        .fontColor(this.palette.inkSecond)
        .width(46)
      Slider({ value: Math.round(val * 100), min: -100, max: 100, step: 1 })
        .selectedColor(this.palette.seal)
        .trackColor(this.palette.slot)
        .layoutWeight(1)
        .onChange((next: number, mode: SliderChangeMode) => {
          if (mode === SliderChangeMode.End || mode === SliderChangeMode.Click) {
            this.store.setLightValue(key, next / 100.0);
          }
        })
      Text(`${Math.round(val * 100)}`)
        .fontSize(11)
        .fontColor(this.palette.inkThird)
        .width(34)
        .textAlign(TextAlign.End)
    }
    .width('100%')
  }

  build() {
    Column() {
      // Top navigation bar: ✕ | 撤销 / 重做 / 复原 | 完成
      Row({ space: 12 }) {
        Text('✕')
          .fontSize(18)
          .fontColor(this.palette.ink)
          .width(44)
          .height(44)
          .textAlign(TextAlign.Center)
          .onClick(() => {
            this.onCancel();
          })

        Row({ space: 14 }) {
          Text('撤销')
            .fontSize(13)
            .fontColor(this.store.canUndo() ? this.palette.ink : this.palette.inkThird)
            .onClick(() => {
              if (this.store.undo()) {
                ArtVennHaptics.trigger('selection_tick');
              }
            })
          Text('重做')
            .fontSize(13)
            .fontColor(this.store.canRedo() ? this.palette.ink : this.palette.inkThird)
            .onClick(() => {
              if (this.store.redo()) {
                ArtVennHaptics.trigger('selection_tick');
              }
            })
          Text('复原')
            .fontSize(13)
            .fontColor(this.palette.inkSecond)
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
          .height(34)
          .fontSize(13)
          .onClick(() => {
            ArtVennHaptics.trigger('success');
            this.onCommit(this.store.recipe);
          })
      }
      .width('100%')
      .padding({ left: 12, right: 16, top: 8, bottom: 8 })

      // Live frameless preview stage on `mat` ground
      Stack({ alignContent: Alignment.Center }) {
        if (this.previewUri.length > 0 && !this.previewUri.startsWith('memory://')) {
          Image(this.previewUri)
            .width('86%')
            .height('86%')
            .objectFit(ImageFit.Contain)
            .rotate({ angle: this.store.recipe.rotationQuarterTurns * 90 + this.store.recipe.straightenDeg })
        } else {
          Column({ space: 6 }) {
            Text('宣纸作品预览')
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(20)
              .fontColor(this.palette.ink)
            Text(`${this.store.sourceFrame.width} × ${this.store.sourceFrame.height}`)
              .fontSize(12)
              .fontColor(this.palette.inkThird)
          }
          .width('72%')
          .height('78%')
          .justifyContent(FlexAlign.Center)
          .backgroundColor(this.palette.paper)
          .border({ width: 0.8, color: this.palette.borderRule })
          .rotate({ angle: this.store.recipe.rotationQuarterTurns * 90 + this.store.recipe.straightenDeg })
        }

        // Subtle calligraphic look tint preview
        Column()
          .width('86%')
          .height('86%')
          .backgroundColor(this.lookOverlayTint())
          .hitTestBehavior(HitTestMode.None)
      }
      .width('100%')
      .layoutWeight(1)
      .backgroundColor(this.palette.mat)

      // Tool controls panel on Xuan paper
      Column({ space: 12 }) {
        // 5-tab tool selector
        Row({ space: 6 }) {
          ForEach(STUDIO_TABS, (tab: ToolTabItem) => {
            Text(tab.label)
              .fontSize(13)
              .fontWeight(this.store.activeTool === tab.id ? FontWeight.Medium : FontWeight.Normal)
              .fontColor(this.store.activeTool === tab.id ? this.palette.seal : this.palette.inkSecond)
              .padding({ left: 12, right: 12, top: 8, bottom: 8 })
              .border({
                width: { bottom: this.store.activeTool === tab.id ? 2 : 0 },
                color: this.palette.seal
              })
              .onClick(() => {
                ArtVennHaptics.trigger('selection_tick');
                this.store.activeTool = tab.id;
              })
          }, (tab: ToolTabItem) => tab.id)
        }
        .width('100%')
        .justifyContent(FlexAlign.SpaceEvenly)
        .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })

        Scroll() {
          Column({ space: 12 }) {
            if (this.store.activeTool === 'crop') {
              Row({ space: 8 }) {
                Button('向右旋转 90°')
                  .type(ButtonType.Capsule)
                  .backgroundColor(this.palette.slot)
                  .fontColor(this.palette.ink)
                  .height(34)
                  .fontSize(12)
                  .onClick(() => {
                    ArtVennHaptics.trigger('selection_tick');
                    this.store.rotateClockwise90();
                  })
                Text(`拉直 ${Math.round(this.store.recipe.straightenDeg)}°`)
                  .fontSize(12)
                  .fontColor(this.palette.inkSecond)
                Slider({ value: Math.round(this.store.recipe.straightenDeg), min: -45, max: 45, step: 1 })
                  .selectedColor(this.palette.seal)
                  .trackColor(this.palette.slot)
                  .layoutWeight(1)
                  .onChange((v: number, mode: SliderChangeMode) => {
                    if (mode === SliderChangeMode.End || mode === SliderChangeMode.Click) {
                      this.store.setStraightenDeg(v);
                    }
                  })
              }
              .width('100%')

              Row({ space: 8 }) {
                ForEach(CROP_ASPECT_OPTIONS.slice(), (opt: CropAspectOption) => {
                  Text(opt.label)
                    .fontSize(12)
                    .fontColor(this.store.recipe.aspectPreset === opt.id ? this.palette.onSeal : this.palette.ink)
                    .padding({ left: 10, right: 10, top: 6, bottom: 6 })
                    .borderRadius(HARMONY_RADII.filterCellVp)
                    .backgroundColor(this.store.recipe.aspectPreset === opt.id ? this.palette.seal : this.palette.slot)
                    .onClick(() => {
                      ArtVennHaptics.trigger('selection_tick');
                      this.store.setAspectPreset(opt.id);
                    })
                }, (opt: CropAspectOption) => opt.id)
              }
              .width('100%')
              .justifyContent(FlexAlign.SpaceBetween)
            } else if (this.store.activeTool === 'perspective') {
              Row({ space: 10 }) {
                Text('垂直透视').fontSize(12).fontColor(this.palette.inkSecond).width(58)
                Slider({
                  value: Math.round(this.store.recipe.perspective.verticalKeystoneDeg),
                  min: -45,
                  max: 45,
                  step: 1
                })
                  .selectedColor(this.palette.seal)
                  .trackColor(this.palette.slot)
                  .layoutWeight(1)
                  .onChange((v: number, mode: SliderChangeMode) => {
                    if (mode === SliderChangeMode.End || mode === SliderChangeMode.Click) {
                      this.store.setKeystone(v, this.store.recipe.perspective.horizontalKeystoneDeg);
                    }
                  })
                Text(`${Math.round(this.store.recipe.perspective.verticalKeystoneDeg)}°`)
                  .fontSize(11)
                  .fontColor(this.palette.inkThird)
                  .width(34)
              }
              .width('100%')

              Row({ space: 10 }) {
                Text('水平透视').fontSize(12).fontColor(this.palette.inkSecond).width(58)
                Slider({
                  value: Math.round(this.store.recipe.perspective.horizontalKeystoneDeg),
                  min: -45,
                  max: 45,
                  step: 1
                })
                  .selectedColor(this.palette.seal)
                  .trackColor(this.palette.slot)
                  .layoutWeight(1)
                  .onChange((v: number, mode: SliderChangeMode) => {
                    if (mode === SliderChangeMode.End || mode === SliderChangeMode.Click) {
                      this.store.setKeystone(this.store.recipe.perspective.verticalKeystoneDeg, v);
                    }
                  })
                Text(`${Math.round(this.store.recipe.perspective.horizontalKeystoneDeg)}°`)
                  .fontSize(11)
                  .fontColor(this.palette.inkThird)
                  .width(34)
              }
              .width('100%')

              Text('重置透视矫正')
                .fontSize(12)
                .fontColor(this.palette.seal)
                .onClick(() => {
                  this.store.resetPerspective();
                })
            } else if (this.store.activeTool === 'light') {
              this.LightSliderRow('曝光', 'exposure', this.store.recipe.light.exposure)
              this.LightSliderRow('鲜明度', 'brilliance', this.store.recipe.light.brilliance)
              this.LightSliderRow('高光', 'highlights', this.store.recipe.light.highlights)
              this.LightSliderRow('阴影', 'shadows', this.store.recipe.light.shadows)
              this.LightSliderRow('对比度', 'contrast', this.store.recipe.light.contrast)
              this.LightSliderRow('亮度', 'brightness', this.store.recipe.light.brightness)
              this.LightSliderRow('黑点', 'blackPoint', this.store.recipe.light.blackPoint)
            } else if (this.store.activeTool === 'look') {
              Row({ space: 8 }) {
                ForEach(PHOTO_LOOK_OPTIONS.slice(), (opt: PhotoLookOption) => {
                  Column({ space: 4 }) {
                    Text(opt.label)
                      .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                      .fontSize(14)
                      .fontColor(this.store.recipe.look === opt.id ? this.palette.onSeal : this.palette.ink)
                  }
                  .padding({ left: 10, right: 10, top: 10, bottom: 10 })
                  .borderRadius(HARMONY_RADII.filterCellVp)
                  .backgroundColor(this.store.recipe.look === opt.id ? this.palette.seal : this.palette.slot)
                  .onClick(() => {
                    ArtVennHaptics.trigger('selection_tick');
                    this.store.setLook(opt.id);
                  })
                }, (opt: PhotoLookOption) => opt.id)
              }
              .width('100%')
              .justifyContent(FlexAlign.SpaceBetween)
            } else {
              // #341 Feed framing (长卷完整留白 / 居中裁切 + 垂直取景) & cover crop reset
              Row({ space: 10 }) {
                Button('完整留白（长卷推荐）')
                  .type(ButtonType.Capsule)
                  .backgroundColor(resolveEffectiveFeedFraming(this.store.recipe).fit === 'contain' ? this.palette.seal : this.palette.slot)
                  .fontColor(resolveEffectiveFeedFraming(this.store.recipe).fit === 'contain' ? this.palette.onSeal : this.palette.ink)
                  .height(36)
                  .fontSize(12)
                  .layoutWeight(1)
                  .onClick(() => {
                    this.store.setFeedFraming({ fit: 'contain' });
                  })

                Button('裁切充满画框')
                  .type(ButtonType.Capsule)
                  .backgroundColor(resolveEffectiveFeedFraming(this.store.recipe).fit === 'cover' ? this.palette.seal : this.palette.slot)
                  .fontColor(resolveEffectiveFeedFraming(this.store.recipe).fit === 'cover' ? this.palette.onSeal : this.palette.ink)
                  .height(36)
                  .fontSize(12)
                  .layoutWeight(1)
                  .onClick(() => {
                    this.store.setFeedFraming({ fit: 'cover', y: 0.5 });
                  })
              }
              .width('100%')

              if (resolveEffectiveFeedFraming(this.store.recipe).fit === 'cover') {
                Row({ space: 10 }) {
                  Text('取景重心').fontSize(12).fontColor(this.palette.inkSecond).width(58)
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
                  Text(`${Math.round((resolveEffectiveFeedFraming(this.store.recipe).y ?? 0.5) * 100)}%`)
                    .fontSize(11)
                    .fontColor(this.palette.inkThird)
                    .width(36)
                }
                .width('100%')
              }
            }
          }
          .width('100%')
          .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, bottom: 20 })
        }
        .height(210)
      }
      .width('100%')
      .backgroundColor(this.palette.paper)
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.mat)
  }
}
