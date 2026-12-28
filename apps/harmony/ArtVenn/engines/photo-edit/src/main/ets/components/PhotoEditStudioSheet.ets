import { MediaCrop } from '@artvenn/core-model';
import {
  ART_VENN_ADAPTIVE,
  ART_VENN_WINDOW_INSETS,
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HarmonyPalette,
  HdsCircularIconButton,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import {
  CROP_ASPECT_OPTIONS,
  CropAspectOption,
  IDENTITY_PERSPECTIVE_QUAD,
  NormalizedPoint,
  PHOTO_LOOK_OPTIONS,
  PhotoEditRecipe,
  PhotoLookOption,
  PhotoLookPreset,
  isPerspectiveIdentity,
  resolveEffectiveFeedFraming,
  resolveLookStrength
} from '../model/PhotoEditRecipe';
import {
  CropDragHandle,
  FittedStageRect,
  applyCropHandleDrag,
  computeFittedStageRect,
  computeStraightenCoverScale,
  hitTestCropHandle
} from '../pipeline/CropGeometry';
import {
  PhotoRgbaFrame,
  downsamplePhotoFrame,
  renderEditedPhotoFrame,
  renderPreviewColorOnly
} from '../pipeline/PhotoEditPipeline';
import {
  PhotoEditStore,
  PhotoEditToolTab,
  PhotoLightChannelKey
} from '../state/PhotoEditStore';
import {
  releasePixelMapSafe,
  rgbaFrameToPixelMap
} from './PixelMapBridge';
import { VernierRulerDial } from './VernierRulerDial';

interface LightChannelMeta {
  readonly key: PhotoLightChannelKey;
  readonly label: string;
  readonly symbol: Resource;
}

const LIGHT_CHANNELS: ReadonlyArray<LightChannelMeta> = [
  { key: 'exposure', label: '曝光', symbol: $r('sys.symbol.sun_max') },
  { key: 'contrast', label: '对比', symbol: $r('sys.symbol.circle_lefthalf_inset_filled') },
  { key: 'highlights', label: '高光', symbol: $r('sys.symbol.highlights') },
  { key: 'shadows', label: '阴影', symbol: $r('sys.symbol.moon_circle_fill') },
  { key: 'brilliance', label: '鲜明', symbol: $r('sys.symbol.lightbulb') },
  { key: 'brightness', label: '暖明', symbol: $r('sys.symbol.sun_min') },
  { key: 'blackPoint', label: '墨黑', symbol: $r('sys.symbol.dark') }
];

interface StudioToolMeta {
  readonly id: PhotoEditToolTab;
  readonly label: string;
  readonly symbol: Resource;
}

const STUDIO_TOOLS: ReadonlyArray<StudioToolMeta> = [
  { id: 'crop', label: '裁剪', symbol: $r('sys.symbol.crop_rotate') },
  { id: 'perspective', label: '四角', symbol: $r('sys.symbol.trapezoid_and_line_vertical') },
  { id: 'light', label: '光线', symbol: $r('sys.symbol.sun_max') },
  { id: 'look', label: '纸拓', symbol: $r('sys.symbol.paintpalette') },
  { id: 'framing', label: '封面', symbol: $r('sys.symbol.picture') }
];

interface CornerHandleMeta {
  readonly id: 'tl' | 'tr' | 'br' | 'bl';
  readonly label: string;
}

const QUAD_CORNERS: ReadonlyArray<CornerHandleMeta> = [
  { id: 'tl', label: '左上' },
  { id: 'tr', label: '右上' },
  { id: 'br', label: '右下' },
  { id: 'bl', label: '左下' }
];

/**
 * Ground-up native HarmonyOS 6 Non-Destructive PhotoEdit Studio (r14):
 * - Real GPU `PixelMap` live preview reflecting EVERY edit accurately (rotation, straighten,
 *   crop, 4-corner homography & keystone warp, all 7 light channels, all 6 calligraphic paper
 *   & rubbing looks + adjustable strength, and live feed/shelf focal framing).
 * - Interactive Crop stage with 4 dark scrim curtains, rule-of-thirds grid, 8 draggable handles
 *   respecting locked aspect ratios, plus tactile Canvas `VernierRulerDial` straighten control.
 * - Real draggable 4-corner quadrilateral homography rectifier + live keystone Vernier dials.
 * - Real miniature look thumbnails rendered from the user's own photo + pinch-to-zoom inspection.
 */
@ComponentV2
export struct PhotoEditStudioSheet {
  @Param @Require store: PhotoEditStore;
  @Param previewUri: string = '';
  @Param isDark: boolean = false;
  @Param onCancel: () => void = () => {};
  @Param onCommit: (recipe: PhotoEditRecipe) => void = () => {};

  @Local private comparingOriginal: boolean = false;
  @Local private selectedLightKey: PhotoLightChannelKey = 'exposure';
  @Local private quadModeActive: boolean = true;
  @Local private quadPreviewRectified: boolean = false;
  @Local private measuredWidthVp: number = 0;
  @Local private stageWidthVp: number = 340;
  @Local private stageHeightVp: number = 360;

  // Live rendered GPU PixelMaps
  @Local private stagePixelMap: PixelMap | undefined = undefined;
  @Local private originalPixelMap: PixelMap | undefined = undefined;
  @Local private lookThumbVersion: number = 0;

  // Crop & quad interactive gesture state
  @Local private activeCropHandle: CropDragHandle = 'none';
  @Local private activeCornerId: '' | 'tl' | 'tr' | 'br' | 'bl' = '';

  // Detail zoom/pan inspection in light & look modes
  @Local private inspectZoom: number = 1.0;
  @Local private inspectPanX: number = 0;
  @Local private inspectPanY: number = 0;

  // Framing vertical drag state
  @Local private draggingFraming: boolean = false;

  private workFrame: PhotoRgbaFrame | undefined = undefined;
  private fastFrame: PhotoRgbaFrame | undefined = undefined;
  private thumbFrame: PhotoRgbaFrame | undefined = undefined;
  private lookThumbMap: Map<PhotoLookPreset, PixelMap> = new Map<PhotoLookPreset, PixelMap>();
  private retiredPixelMaps: PixelMap[] = [];
  private renderThrottleTimer: number = -1;
  private lastStageKey: string = '';

  // Gesture baselines
  private cropDragStartRect: MediaCrop = { x: 0, y: 0, width: 1, height: 1 };
  private cornerDragStartPt: NormalizedPoint = { x: 0, y: 0 };
  private inspectPinchStart: number = 1.0;
  private inspectPanStartX: number = 0;
  private inspectPanStartY: number = 0;
  private framingDragStartY: number = 0.5;

  private readonly cropOverlaySettings: RenderingContextSettings = new RenderingContextSettings(true);
  private readonly cropOverlayCtx: CanvasRenderingContext2D = new CanvasRenderingContext2D(this.cropOverlaySettings);
  private readonly quadOverlaySettings: RenderingContextSettings = new RenderingContextSettings(true);
  private readonly quadOverlayCtx: CanvasRenderingContext2D = new CanvasRenderingContext2D(this.quadOverlaySettings);

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Computed
  get useSideBySideStudio(): boolean {
    const w = this.measuredWidthVp > 180 ? this.measuredWidthVp : ART_VENN_ADAPTIVE.windowWidthVp;
    return !ART_VENN_ADAPTIVE.isHoverMode && w >= 600;
  }

  aboutToAppear(): void {
    this.rebuildSourceFrames();
    this.renderStagePixelMap(false, true);
  }

  aboutToDisappear(): void {
    if (this.renderThrottleTimer !== -1) {
      clearTimeout(this.renderThrottleTimer);
      this.renderThrottleTimer = -1;
    }
    releasePixelMapSafe(this.stagePixelMap);
    releasePixelMapSafe(this.originalPixelMap);
    this.stagePixelMap = undefined;
    this.originalPixelMap = undefined;
    this.lookThumbMap.forEach((pm: PixelMap) => {
      releasePixelMapSafe(pm);
    });
    this.lookThumbMap.clear();
    for (let i = 0; i < this.retiredPixelMaps.length; i++) {
      releasePixelMapSafe(this.retiredPixelMaps[i]);
    }
    this.retiredPixelMaps = [];
  }

  @Monitor('store.sourceFrame', 'store.itemKey')
  onSourceFrameChanged(): void {
    this.inspectZoom = 1.0;
    this.inspectPanX = 0;
    this.inspectPanY = 0;
    this.quadPreviewRectified = false;
    this.rebuildSourceFrames();
    this.renderStagePixelMap(false, true);
  }

  @Monitor('store.activeTool')
  onActiveToolChanged(): void {
    this.inspectZoom = 1.0;
    this.inspectPanX = 0;
    this.inspectPanY = 0;
    if (this.store.activeTool !== 'perspective') {
      this.quadPreviewRectified = false;
    }
    this.renderStagePixelMap(false, true);
    this.drawCropOverlay();
    this.drawQuadOverlay();
  }

  @Monitor('store.recipe')
  onRecipeChanged(): void {
    this.scheduleStageRender(false);
    this.drawCropOverlay();
    this.drawQuadOverlay();
  }

  private retirePixelMapLater(oldPm: PixelMap | undefined): void {
    if (oldPm === undefined) {
      return;
    }
    this.retiredPixelMaps.push(oldPm);
    while (this.retiredPixelMaps.length > 2) {
      const oldest = this.retiredPixelMaps.shift();
      releasePixelMapSafe(oldest);
    }
  }

  private rebuildSourceFrames(): void {
    const src = this.store.sourceFrame;
    this.workFrame = downsamplePhotoFrame(src, 440);
    this.fastFrame = downsamplePhotoFrame(this.workFrame, 220);
    this.thumbFrame = downsamplePhotoFrame(this.workFrame, 84);
    const oldOrig = this.originalPixelMap;
    this.originalPixelMap = rgbaFrameToPixelMap(this.workFrame);
    this.retirePixelMapLater(oldOrig);
    this.rebuildLookThumbnails();
  }

  private rebuildLookThumbnails(): void {
    if (this.thumbFrame === undefined) {
      return;
    }
    const nextMap: Map<PhotoLookPreset, PixelMap> = new Map<PhotoLookPreset, PixelMap>();
    for (let i = 0; i < PHOTO_LOOK_OPTIONS.length; i++) {
      const lookId = PHOTO_LOOK_OPTIONS[i].id;
      const rendered = renderPreviewColorOnly(this.thumbFrame, this.store.recipe.light, lookId, 1.0);
      const pm = rgbaFrameToPixelMap(rendered);
      if (pm !== undefined) {
        nextMap.set(lookId, pm);
      }
    }
    const prevMap = this.lookThumbMap;
    this.lookThumbMap = nextMap;
    this.lookThumbVersion += 1;
    prevMap.forEach((pm: PixelMap) => {
      this.retirePixelMapLater(pm);
    });
  }

  private isUncroppedInteractiveCropStage(): boolean {
    return this.store.activeTool === 'crop' && !this.comparingOriginal;
  }

  private isInteractiveQuadStage(): boolean {
    return this.store.activeTool === 'perspective' && this.quadModeActive && !this.quadPreviewRectified && !this.comparingOriginal;
  }

  private rotatedUncroppedAspect(): number {
    const src = this.store.sourceFrame;
    const swapped = this.store.recipe.rotationQuarterTurns === 1 || this.store.recipe.rotationQuarterTurns === 3;
    const w = Math.max(1, swapped ? src.height : src.width);
    const h = Math.max(1, swapped ? src.width : src.height);
    return w / h;
  }

  private effectiveCroppedAspect(): number {
    const base = this.rotatedUncroppedAspect();
    const c = this.store.recipe.crop;
    if (c === null) {
      return base;
    }
    return Math.max(0.15, Math.min(6.0, (base * c.width) / Math.max(0.01, c.height)));
  }

  private activeStageFittedRect(): FittedStageRect {
    const isQuad = this.isInteractiveQuadStage();
    const isCrop = this.isUncroppedInteractiveCropStage();
    const aspect = (isCrop || isQuad) ? this.rotatedUncroppedAspect() : this.effectiveCroppedAspect();
    const inset = isQuad ? 26 : (isCrop ? 20 : 12);
    return computeFittedStageRect(this.stageWidthVp, this.stageHeightVp, aspect, inset);
  }

  private activeCropRect(): MediaCrop {
    return this.store.recipe.crop !== null ? this.store.recipe.crop : { x: 0, y: 0, width: 1, height: 1 };
  }

  private buildStageRenderRecipe(): PhotoEditRecipe {
    const r = this.store.recipe;
    if (this.store.activeTool === 'crop') {
      // Uncropped image with perspective + light + look applied; straighten runs on GPU for 120fps feel!
      return {
        rotationQuarterTurns: r.rotationQuarterTurns,
        straightenDeg: 0,
        crop: null,
        aspectPreset: 'free',
        perspective: r.perspective,
        light: r.light,
        look: r.look,
        lookStrength: resolveLookStrength(r),
        feedFraming: r.feedFraming,
        coverCrop: r.coverCrop
      };
    }
    if (this.store.activeTool === 'perspective' && this.quadModeActive && !this.quadPreviewRectified) {
      // Unwarped image under draggable 4-corner quad pins
      return {
        rotationQuarterTurns: r.rotationQuarterTurns,
        straightenDeg: 0,
        crop: null,
        aspectPreset: 'free',
        perspective: IDENTITY_PERSPECTIVE_QUAD,
        light: r.light,
        look: r.look,
        lookStrength: resolveLookStrength(r),
        feedFraming: r.feedFraming,
        coverCrop: r.coverCrop
      };
    }
    return r;
  }

  private stageSignature(recipe: PhotoEditRecipe, useFast: boolean): string {
    const l = recipe.light;
    const p = recipe.perspective;
    const c = recipe.crop;
    return [
      useFast ? 'f' : 'h',
      recipe.rotationQuarterTurns,
      recipe.straightenDeg.toFixed(1),
      c ? `${c.x.toFixed(3)},${c.y.toFixed(3)},${c.width.toFixed(3)},${c.height.toFixed(3)}` : 'full',
      `${p.verticalKeystoneDeg.toFixed(1)},${p.horizontalKeystoneDeg.toFixed(1)},${p.topLeft.x.toFixed(3)},${p.topLeft.y.toFixed(3)},${p.topRight.x.toFixed(3)},${p.topRight.y.toFixed(3)},${p.bottomRight.x.toFixed(3)},${p.bottomRight.y.toFixed(3)},${p.bottomLeft.x.toFixed(3)},${p.bottomLeft.y.toFixed(3)}`,
      `${l.exposure.toFixed(2)},${l.contrast.toFixed(2)},${l.highlights.toFixed(2)},${l.shadows.toFixed(2)},${l.brilliance.toFixed(2)},${l.brightness.toFixed(2)},${l.blackPoint.toFixed(2)}`,
      recipe.look,
      resolveLookStrength(recipe).toFixed(2)
    ].join('|');
  }

  private scheduleStageRender(useFast: boolean): void {
    if (!useFast) {
      if (this.renderThrottleTimer !== -1) {
        clearTimeout(this.renderThrottleTimer);
        this.renderThrottleTimer = -1;
      }
      this.renderStagePixelMap(false, false);
      return;
    }
    if (this.renderThrottleTimer !== -1) {
      return;
    }
    this.renderThrottleTimer = setTimeout(() => {
      this.renderThrottleTimer = -1;
      this.renderStagePixelMap(true, false);
    }, 36);
  }

  private renderStagePixelMap(useFast: boolean, force: boolean): void {
    const base = useFast ? (this.fastFrame ?? this.workFrame) : this.workFrame;
    if (base === undefined) {
      return;
    }
    const renderRecipe = this.buildStageRenderRecipe();
    const key = this.stageSignature(renderRecipe, useFast);
    if (!force && key === this.lastStageKey && this.stagePixelMap !== undefined) {
      return;
    }
    this.lastStageKey = key;
    const rendered = renderEditedPhotoFrame(base, renderRecipe);
    const nextPm = rgbaFrameToPixelMap(rendered);
    if (nextPm !== undefined) {
      const oldPm = this.stagePixelMap;
      this.stagePixelMap = nextPm;
      this.retirePixelMapLater(oldPm);
    }
  }

  private lightValueOf(key: PhotoLightChannelKey): number {
    const l = this.store.recipe.light;
    if (key === 'exposure') return l.exposure;
    if (key === 'brilliance') return l.brilliance;
    if (key === 'highlights') return l.highlights;
    if (key === 'shadows') return l.shadows;
    if (key === 'contrast') return l.contrast;
    if (key === 'brightness') return l.brightness;
    return l.blackPoint;
  }

  private isLightModified(key: PhotoLightChannelKey): boolean {
    return Math.abs(this.lightValueOf(key)) >= 0.01;
  }

  private lookDisplayLabel(opt: PhotoLookOption): string {
    if (opt.id === 'original') return '原色';
    if (opt.id === 'xuan_paper') return '素宣';
    if (opt.id === 'clear_ink') return '清墨';
    if (opt.id === 'wujin_rubbing') return '乌金拓';
    if (opt.id === 'chanyi_rubbing') return '蝉翼拓';
    if (opt.id === 'vermilion_rubbing') return '朱拓';
    return opt.label;
  }

  private getCornerPoint(id: 'tl' | 'tr' | 'br' | 'bl'): NormalizedPoint {
    const p = this.store.recipe.perspective;
    if (id === 'tl') return p.topLeft;
    if (id === 'tr') return p.topRight;
    if (id === 'br') return p.bottomRight;
    return p.bottomLeft;
  }

  private drawCropOverlay(): void {
    const w = this.cropOverlayCtx.width;
    const h = this.cropOverlayCtx.height;
    if (w <= 8 || h <= 8) {
      return;
    }
    this.cropOverlayCtx.clearRect(0, 0, w, h);
    if (!this.isUncroppedInteractiveCropStage()) {
      return;
    }
    const rect = computeFittedStageRect(w, h, this.rotatedUncroppedAspect(), 20);
    const crop = this.activeCropRect();
    const l = rect.x + crop.x * rect.width;
    const t = rect.y + crop.y * rect.height;
    const cw = crop.width * rect.width;
    const ch = crop.height * rect.height;
    const r = l + cw;
    const b = t + ch;

    // 4 outer dark scrim curtains around active crop window
    this.cropOverlayCtx.fillStyle = this.activeCropHandle !== 'none'
      ? 'rgba(14, 13, 11, 0.72)'
      : 'rgba(14, 13, 11, 0.56)';
    this.cropOverlayCtx.fillRect(0, 0, w, t);
    this.cropOverlayCtx.fillRect(0, b, w, Math.max(0, h - b));
    this.cropOverlayCtx.fillRect(0, t, l, ch);
    this.cropOverlayCtx.fillRect(r, t, Math.max(0, w - r), ch);

    // Rule-of-thirds interior guides (prominent while dragging)
    this.cropOverlayCtx.strokeStyle = this.activeCropHandle !== 'none'
      ? 'rgba(244, 240, 230, 0.55)'
      : 'rgba(244, 240, 230, 0.24)';
    this.cropOverlayCtx.lineWidth = 0.8;
    for (let i = 1; i <= 2; i++) {
      const gx = l + (cw * i) / 3;
      const gy = t + (ch * i) / 3;
      this.cropOverlayCtx.beginPath();
      this.cropOverlayCtx.moveTo(gx, t);
      this.cropOverlayCtx.lineTo(gx, b);
      this.cropOverlayCtx.moveTo(l, gy);
      this.cropOverlayCtx.lineTo(r, gy);
      this.cropOverlayCtx.stroke();
    }

    // Crisp outer border frame
    this.cropOverlayCtx.strokeStyle = 'rgba(248, 245, 237, 0.90)';
    this.cropOverlayCtx.lineWidth = 1.2;
    this.cropOverlayCtx.strokeRect(l, t, cw, ch);

    // 4 L-shaped corner brackets + 4 edge midpoint bars
    const arm = Math.min(20, cw * 0.28, ch * 0.28);
    const drawCorner = (cx: number, cy: number, dx: number, dy: number, active: boolean): void => {
      this.cropOverlayCtx.beginPath();
      this.cropOverlayCtx.moveTo(cx + dx * arm, cy);
      this.cropOverlayCtx.lineTo(cx, cy);
      this.cropOverlayCtx.lineTo(cx, cy + dy * arm);
      this.cropOverlayCtx.strokeStyle = active ? '#CE6F54' : '#FCFAF5';
      this.cropOverlayCtx.lineWidth = active ? 3.6 : 3.0;
      this.cropOverlayCtx.stroke();
    };
    drawCorner(l, t, 1, 1, this.activeCropHandle === 'tl');
    drawCorner(r, t, -1, 1, this.activeCropHandle === 'tr');
    drawCorner(r, b, -1, -1, this.activeCropHandle === 'br');
    drawCorner(l, b, 1, -1, this.activeCropHandle === 'bl');

    const edgeLen = Math.min(22, cw * 0.22, ch * 0.22);
    const drawEdge = (x1: number, y1: number, x2: number, y2: number, active: boolean): void => {
      this.cropOverlayCtx.beginPath();
      this.cropOverlayCtx.moveTo(x1, y1);
      this.cropOverlayCtx.lineTo(x2, y2);
      this.cropOverlayCtx.strokeStyle = active ? '#CE6F54' : '#FCFAF5';
      this.cropOverlayCtx.lineWidth = active ? 3.2 : 2.6;
      this.cropOverlayCtx.stroke();
    };
    drawEdge((l + r) * 0.5 - edgeLen * 0.5, t, (l + r) * 0.5 + edgeLen * 0.5, t, this.activeCropHandle === 't');
    drawEdge((l + r) * 0.5 - edgeLen * 0.5, b, (l + r) * 0.5 + edgeLen * 0.5, b, this.activeCropHandle === 'b');
    drawEdge(l, (t + b) * 0.5 - edgeLen * 0.5, l, (t + b) * 0.5 + edgeLen * 0.5, this.activeCropHandle === 'l');
    drawEdge(r, (t + b) * 0.5 - edgeLen * 0.5, r, (t + b) * 0.5 + edgeLen * 0.5, this.activeCropHandle === 'r');
  }

  private drawQuadOverlay(): void {
    const w = this.quadOverlayCtx.width;
    const h = this.quadOverlayCtx.height;
    if (w <= 8 || h <= 8) {
      return;
    }
    this.quadOverlayCtx.clearRect(0, 0, w, h);
    if (!this.isInteractiveQuadStage()) {
      return;
    }
    const rect = computeFittedStageRect(w, h, this.rotatedUncroppedAspect(), 26);
    const p = this.store.recipe.perspective;
    const tlX = rect.x + p.topLeft.x * rect.width;
    const tlY = rect.y + p.topLeft.y * rect.height;
    const trX = rect.x + p.topRight.x * rect.width;
    const trY = rect.y + p.topRight.y * rect.height;
    const brX = rect.x + p.bottomRight.x * rect.width;
    const brY = rect.y + p.bottomRight.y * rect.height;
    const blX = rect.x + p.bottomLeft.x * rect.width;
    const blY = rect.y + p.bottomLeft.y * rect.height;

    // Subtle interior perspective grid lines (3x3)
    this.quadOverlayCtx.strokeStyle = 'rgba(206, 111, 84, 0.36)';
    this.quadOverlayCtx.lineWidth = 0.9;
    for (let i = 1; i <= 2; i++) {
      const f = i / 3.0;
      const topX = tlX + (trX - tlX) * f;
      const topY = tlY + (trY - tlY) * f;
      const botX = blX + (brX - blX) * f;
      const botY = blY + (brY - blY) * f;
      const leftX = tlX + (blX - tlX) * f;
      const leftY = tlY + (blY - tlY) * f;
      const rightX = trX + (brX - trX) * f;
      const rightY = trY + (brY - trY) * f;
      this.quadOverlayCtx.beginPath();
      this.quadOverlayCtx.moveTo(topX, topY);
      this.quadOverlayCtx.lineTo(botX, botY);
      this.quadOverlayCtx.moveTo(leftX, leftY);
      this.quadOverlayCtx.lineTo(rightX, rightY);
      this.quadOverlayCtx.stroke();
    }

    // Main quadrilateral perimeter in seal red
    this.quadOverlayCtx.beginPath();
    this.quadOverlayCtx.moveTo(tlX, tlY);
    this.quadOverlayCtx.lineTo(trX, trY);
    this.quadOverlayCtx.lineTo(brX, brY);
    this.quadOverlayCtx.lineTo(blX, blY);
    this.quadOverlayCtx.closePath();
    this.quadOverlayCtx.strokeStyle = '#CE6F54';
    this.quadOverlayCtx.lineWidth = 2.0;
    this.quadOverlayCtx.stroke();
  }

  @Builder
  StageQuickActionRow() {
    Row({ space: 8 }) {
      Row({ space: 5 }) {
        SymbolGlyph($r('sys.symbol.arrow_clockwise'))
          .fontSize(14)
          .fontColor(['#F4F0E6'])
        Text('旋转')
          .fontSize(12)
          .fontColor('#F4F0E6')
      }
      .height(32)
      .padding({ left: 11, right: 11 })
      .borderRadius(HARMONY_RADII.capsuleVp)
      .backgroundColor('#332E29')
      .onClick(() => {
        ArtVennHaptics.trigger('selection_tick');
        this.store.rotateClockwise90();
      })

      Row({ space: 5 }) {
        SymbolGlyph($r('sys.symbol.wand_and_stars_fill'))
          .fontSize(13)
          .fontColor([Math.abs(this.store.recipe.straightenDeg) > 0.05 ? '#FFFFFF' : '#E28A6F'])
        Text(Math.abs(this.store.recipe.straightenDeg) > 0.05 ? `拉直 ${this.store.recipe.straightenDeg.toFixed(1)}°` : '水平摆正')
          .fontSize(12)
          .fontWeight(FontWeight.Medium)
          .fontColor(Math.abs(this.store.recipe.straightenDeg) > 0.05 ? '#FFFFFF' : '#E28A6F')
      }
      .height(32)
      .padding({ left: 11, right: 11 })
      .borderRadius(HARMONY_RADII.capsuleVp)
      .backgroundColor(Math.abs(this.store.recipe.straightenDeg) > 0.05 ? this.palette.seal : '#332E29')
      .onClick(() => {
        ArtVennHaptics.trigger('toggle_on');
        this.store.applyAutoLevel();
      })

      Blank()

      Row({ space: 5 }) {
        SymbolGlyph(this.comparingOriginal ? $r('sys.symbol.eye') : $r('sys.symbol.eye_slash'))
          .fontSize(13)
          .fontColor([this.comparingOriginal ? '#1A1916' : '#D9D2C5'])
        Text(this.comparingOriginal ? '原图' : '按住对比')
          .fontSize(12)
          .fontColor(this.comparingOriginal ? '#1A1916' : '#D9D2C5')
      }
      .height(32)
      .padding({ left: 11, right: 11 })
      .borderRadius(HARMONY_RADII.capsuleVp)
      .backgroundColor(this.comparingOriginal ? '#F4F0E6' : '#332E29')
      .onTouch((e: TouchEvent) => {
        if (e.type === TouchType.Down) {
          this.comparingOriginal = true;
        } else if (e.type === TouchType.Up || e.type === TouchType.Cancel) {
          this.comparingOriginal = false;
        }
      })
    }
    .width('100%')
    .height(44)
    .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp })
    .backgroundColor('#171613')
  }

  @Builder
  CornerDragPin(corner: CornerHandleMeta, rect: FittedStageRect) {
    Stack({ alignContent: Alignment.Center }) {
      Column()
        .width(this.activeCornerId === corner.id ? 26 : 20)
        .height(this.activeCornerId === corner.id ? 26 : 20)
        .borderRadius(13)
        .backgroundColor(this.activeCornerId === corner.id ? '#CE6F54' : '#E6F8F5ED')
        .border({ width: 2.2, color: this.activeCornerId === corner.id ? '#FFFFFF' : '#B34A32' })

      Column()
        .width(5)
        .height(5)
        .borderRadius(2.5)
        .backgroundColor(this.activeCornerId === corner.id ? '#FFFFFF' : '#B34A32')
    }
    .width(44)
    .height(44)
    .position({
      x: rect.x + this.getCornerPoint(corner.id).x * rect.width - 22,
      y: rect.y + this.getCornerPoint(corner.id).y * rect.height - 22
    })
    .gesture(
      PanGesture({ distance: 1 })
        .onActionStart(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.activeCornerId = corner.id;
          this.cornerDragStartPt = this.getCornerPoint(corner.id);
          this.store.beginContinuousEdit();
        })
        .onActionUpdate((e: GestureEvent) => {
          const safeW = Math.max(1, rect.width);
          const safeH = Math.max(1, rect.height);
          const nx = Math.max(0, Math.min(1, this.cornerDragStartPt.x + e.offsetX / safeW));
          const ny = Math.max(0, Math.min(1, this.cornerDragStartPt.y + e.offsetY / safeH));
          if (this.store.previewPerspectiveCorner(corner.id, { x: nx, y: ny })) {
            this.drawQuadOverlay();
          }
        })
        .onActionEnd(() => {
          this.activeCornerId = '';
          this.store.commitContinuousEdit();
          this.drawQuadOverlay();
        })
        .onActionCancel(() => {
          this.activeCornerId = '';
          this.store.commitContinuousEdit();
          this.drawQuadOverlay();
        })
    )
  }

  @Builder
  FramingInteractiveStage() {
    Column({ space: 14 }) {
      // Main live interactive framing window matching Discover card aspect (1:1.15)
      Stack({ alignContent: Alignment.Center }) {
        if (this.stagePixelMap !== undefined) {
          Image(this.stagePixelMap)
            .width('100%')
            .height('100%')
            .objectFit(resolveEffectiveFeedFraming(this.store.recipe).fit === 'cover' ? ImageFit.Cover : ImageFit.Contain)
            .objectRepeat(ImageRepeat.NoRepeat)
            .translate({
              x: 0,
              y: resolveEffectiveFeedFraming(this.store.recipe).fit === 'cover'
                ? ((0.5 - (resolveEffectiveFeedFraming(this.store.recipe).y ?? 0.5)) * 72)
                : 0
            })
        } else if (this.previewUri.length > 0 && !this.previewUri.startsWith('memory://')) {
          Image(this.previewUri)
            .width('100%')
            .height('100%')
            .objectFit(resolveEffectiveFeedFraming(this.store.recipe).fit === 'cover' ? ImageFit.Cover : ImageFit.Contain)
        }

        // Subtle focal horizon guide while dragging
        if (resolveEffectiveFeedFraming(this.store.recipe).fit === 'cover') {
          Column()
            .width('100%')
            .height(1)
            .backgroundColor(this.draggingFraming ? '#CE6F54' : '#55F4F0E6')
            .hitTestBehavior(HitTestMode.None)

          Text(this.draggingFraming
            ? `垂直焦点 ${Math.round((resolveEffectiveFeedFraming(this.store.recipe).y ?? 0.5) * 100)}%`
            : '上下拖动调整发现流裁切重心')
            .fontSize(11)
            .fontColor('#F4F0E6')
            .padding({ left: 10, right: 10, top: 4, bottom: 4 })
            .borderRadius(12)
            .backgroundColor('#AA171613')
            .position({ x: 10, y: 10 })
            .hitTestBehavior(HitTestMode.None)
        }
      }
      .width(Math.min(252, Math.max(180, this.stageWidthVp - 44)))
      .height(Math.min(286, Math.max(204, this.stageHeightVp - 34)))
      .borderRadius(8)
      .clip(true)
      .backgroundColor('#25231F')
      .border({ width: 1, color: this.draggingFraming ? '#CE6F54' : '#403C36' })
      .gesture(
        PanGesture({ direction: PanDirection.Vertical, distance: 3 })
          .onActionStart(() => {
            if (resolveEffectiveFeedFraming(this.store.recipe).fit !== 'cover') {
              return;
            }
            this.draggingFraming = true;
            this.framingDragStartY = resolveEffectiveFeedFraming(this.store.recipe).y ?? 0.5;
            this.store.beginContinuousEdit();
          })
          .onActionUpdate((e: GestureEvent) => {
            if (!this.draggingFraming) {
              return;
            }
            const nextY = Math.max(0, Math.min(1, Math.round((this.framingDragStartY - e.offsetY / 200.0) * 100) / 100));
            this.store.previewFeedFraming({ fit: 'cover', y: nextY });
          })
          .onActionEnd(() => {
            if (this.draggingFraming) {
              this.draggingFraming = false;
              this.store.commitContinuousEdit();
            }
          })
          .onActionCancel(() => {
            if (this.draggingFraming) {
              this.draggingFraming = false;
              this.store.commitContinuousEdit();
            }
          })
      )
    }
    .width('100%')
    .height('100%')
    .justifyContent(FlexAlign.Center)
    .alignItems(HorizontalAlign.Center)
  }

  @Builder
  LiveCanvasStage() {
    Stack({ alignContent: Alignment.TopStart }) {
      if (this.store.activeTool === 'framing' && !this.comparingOriginal) {
        this.FramingInteractiveStage()
      } else {
        // Fitted image layer inside exact computed rect
        Stack({ alignContent: Alignment.Center }) {
          if (this.comparingOriginal && this.originalPixelMap !== undefined) {
            Image(this.originalPixelMap)
              .width('100%')
              .height('100%')
              .objectFit(ImageFit.Contain)
              .syncLoad(true)
              .draggable(false)
          } else if (this.stagePixelMap !== undefined) {
            Image(this.stagePixelMap)
              .width('100%')
              .height('100%')
              .objectFit(ImageFit.Fill)
              .syncLoad(true)
              .draggable(false)
              .scale(
                this.isUncroppedInteractiveCropStage()
                  ? {
                      x: computeStraightenCoverScale(this.store.recipe.straightenDeg, this.rotatedUncroppedAspect()),
                      y: computeStraightenCoverScale(this.store.recipe.straightenDeg, this.rotatedUncroppedAspect())
                    }
                  : { x: this.inspectZoom, y: this.inspectZoom }
              )
              .rotate({
                angle: this.isUncroppedInteractiveCropStage() ? this.store.recipe.straightenDeg : 0
              })
              .translate({
                x: this.isUncroppedInteractiveCropStage() ? 0 : this.inspectPanX,
                y: this.isUncroppedInteractiveCropStage() ? 0 : this.inspectPanY
              })
          } else if (this.previewUri.length > 0 && !this.previewUri.startsWith('memory://')) {
            Image(this.previewUri)
              .width('100%')
              .height('100%')
              .objectFit(ImageFit.Contain)
              .draggable(false)
          }
        }
        .width(this.activeStageFittedRect().width)
        .height(this.activeStageFittedRect().height)
        .position({
          x: this.activeStageFittedRect().x,
          y: this.activeStageFittedRect().y
        })
        .clip(true)

        // Interactive Crop Overlay (`裁剪` mode): 4 curtains + rule-of-thirds + 8 draggable handles
        if (this.isUncroppedInteractiveCropStage()) {
          Canvas(this.cropOverlayCtx)
            .width('100%')
            .height('100%')
            .onReady(() => {
              this.drawCropOverlay();
            })
            .onAreaChange(() => {
              this.drawCropOverlay();
            })
            .gesture(
              PanGesture({ distance: 2 })
                .onActionStart((e: GestureEvent) => {
                  const rect = this.activeStageFittedRect();
                  const startCrop = this.activeCropRect();
                  const fx = e.fingerList.length > 0 ? e.fingerList[0].localX : rect.x + rect.width * 0.5;
                  const fy = e.fingerList.length > 0 ? e.fingerList[0].localY : rect.y + rect.height * 0.5;
                  const hit = hitTestCropHandle(fx, fy, rect, startCrop, 30);
                  this.activeCropHandle = hit;
                  this.cropDragStartRect = startCrop;
                  if (hit !== 'none') {
                    ArtVennHaptics.trigger('selection_tick');
                    this.store.beginContinuousEdit();
                  }
                  this.drawCropOverlay();
                })
                .onActionUpdate((e: GestureEvent) => {
                  if (this.activeCropHandle === 'none') {
                    return;
                  }
                  const rect = this.activeStageFittedRect();
                  const dxNorm = e.offsetX / Math.max(1, rect.width);
                  const dyNorm = e.offsetY / Math.max(1, rect.height);
                  const nextCrop = applyCropHandleDrag(
                    this.cropDragStartRect,
                    this.activeCropHandle,
                    dxNorm,
                    dyNorm,
                    this.rotatedUncroppedAspect(),
                    this.store.recipe.aspectPreset
                  );
                  this.store.previewCropKeepingPreset(nextCrop);
                  this.drawCropOverlay();
                })
                .onActionEnd(() => {
                  if (this.activeCropHandle !== 'none') {
                    this.activeCropHandle = 'none';
                    this.store.commitContinuousEdit();
                    this.drawCropOverlay();
                  }
                })
                .onActionCancel(() => {
                  if (this.activeCropHandle !== 'none') {
                    this.activeCropHandle = 'none';
                    this.store.commitContinuousEdit();
                    this.drawCropOverlay();
                  }
                })
            )
        }

        // Interactive 4-Corner Homography Quad Overlay (`四角拉直` mode)
        if (this.isInteractiveQuadStage()) {
          Canvas(this.quadOverlayCtx)
            .width('100%')
            .height('100%')
            .hitTestBehavior(HitTestMode.None)
            .onReady(() => {
              this.drawQuadOverlay();
            })
            .onAreaChange(() => {
              this.drawQuadOverlay();
            })

          ForEach(QUAD_CORNERS.slice(), (corner: CornerHandleMeta) => {
            this.CornerDragPin(corner, this.activeStageFittedRect())
          }, (corner: CornerHandleMeta) => `quad_pin_${corner.id}`)

          if (this.activeCornerId.length > 0) {
            Text(`拖动 ${this.activeCornerId === 'tl' ? '左上角' : (this.activeCornerId === 'tr' ? '右上角' : (this.activeCornerId === 'br' ? '右下角' : '左下角'))} 对齐碑帖边角`)
              .fontSize(11)
              .fontColor('#F4F0E6')
              .padding({ left: 10, right: 10, top: 4, bottom: 4 })
              .borderRadius(12)
              .backgroundColor('#CC171613')
              .position({ x: 14, y: 10 })
              .hitTestBehavior(HitTestMode.None)
          }
        }

        // 2-Finger Pinch-to-Zoom & Pan Inspection Overlay in `光线` / `纸拓` modes
        if ((this.store.activeTool === 'light' || this.store.activeTool === 'look') && !this.comparingOriginal) {
          Column()
            .width('100%')
            .height('100%')
            .backgroundColor(Color.Transparent)
            .gesture(
              GestureGroup(
                GestureMode.Parallel,
                TapGesture({ count: 2 })
                  .onAction(() => {
                    this.inspectZoom = 1.0;
                    this.inspectPanX = 0;
                    this.inspectPanY = 0;
                  }),
                PinchGesture()
                  .onActionStart(() => {
                    this.inspectPinchStart = this.inspectZoom;
                  })
                  .onActionUpdate((e: GestureEvent) => {
                    const nextZ = Math.max(1.0, Math.min(4.0, this.inspectPinchStart * e.scale));
                    this.inspectZoom = nextZ;
                    if (nextZ <= 1.02) {
                      this.inspectPanX = 0;
                      this.inspectPanY = 0;
                    }
                  }),
                PanGesture({ distance: 4 })
                  .onActionStart(() => {
                    this.inspectPanStartX = this.inspectPanX;
                    this.inspectPanStartY = this.inspectPanY;
                  })
                  .onActionUpdate((e: GestureEvent) => {
                    if (this.inspectZoom <= 1.02) {
                      return;
                    }
                    const maxOff = (this.inspectZoom - 1.0) * 120;
                    this.inspectPanX = Math.max(-maxOff, Math.min(maxOff, this.inspectPanStartX + e.offsetX));
                    this.inspectPanY = Math.max(-maxOff, Math.min(maxOff, this.inspectPanStartY + e.offsetY));
                  })
              )
            )
        }
      }

      if (this.comparingOriginal) {
        Row() {
          Text('原图对比')
            .fontSize(12)
            .fontWeight(FontWeight.Medium)
            .fontColor('#1A1916')
            .padding({ left: 12, right: 12, top: 5, bottom: 5 })
            .borderRadius(HARMONY_RADII.capsuleVp)
            .backgroundColor('#EBF4F0E6')
        }
        .width('100%')
        .justifyContent(FlexAlign.Center)
        .position({ x: 0, y: 10 })
        .hitTestBehavior(HitTestMode.None)
      } else if (this.inspectZoom > 1.05 && (this.store.activeTool === 'light' || this.store.activeTool === 'look')) {
        Text(`${this.inspectZoom.toFixed(1)}× · 双击复原`)
          .fontSize(11)
          .fontColor('#F4F0E6')
          .padding({ left: 10, right: 10, top: 4, bottom: 4 })
          .borderRadius(12)
          .backgroundColor('#AA171613')
          .position({ x: 14, y: 10 })
          .hitTestBehavior(HitTestMode.None)
      }
    }
    .width('100%')
    .layoutWeight(1)
    .backgroundColor('#171613')
    .clip(true)
    .onAreaChange((_oldArea: Area, newArea: Area) => {
      const w = Number(newArea.width);
      const h = Number(newArea.height);
      if (Number.isFinite(w) && Number.isFinite(h) && w > 40 && h > 40) {
        if (Math.abs(w - this.stageWidthVp) >= 1 || Math.abs(h - this.stageHeightVp) >= 1) {
          this.stageWidthVp = w;
          this.stageHeightVp = h;
          this.drawCropOverlay();
          this.drawQuadOverlay();
        }
      }
    })
  }

  @Builder
  ActiveToolControlsBody() {
    Column({ space: 10 }) {
      if (this.store.activeTool === 'crop') {
        VernierRulerDial({
          value: this.store.recipe.straightenDeg,
          min: -45,
          max: 45,
          step: 0.5,
          majorEvery: 5,
          resetValue: 0,
          unitSuffix: '°',
          label: '水平拉直',
          isDark: this.isDark,
          onDialStart: () => {
            this.store.beginContinuousEdit();
          },
          onChangeLive: (v: number) => {
            this.store.previewStraightenDeg(v);
          },
          onCommit: () => {
            this.store.commitContinuousEdit();
          }
        })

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
        Row({ space: 8 }) {
          Text('四角拉直')
            .fontSize(12)
            .fontWeight(this.quadModeActive ? FontWeight.Medium : FontWeight.Normal)
            .fontColor(this.quadModeActive ? this.palette.onSeal : this.palette.inkSecond)
            .padding({ left: 12, right: 12, top: 6, bottom: 6 })
            .borderRadius(HARMONY_RADII.capsuleVp)
            .backgroundColor(this.quadModeActive ? this.palette.seal : this.palette.grouped)
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.quadModeActive = true;
              this.quadPreviewRectified = false;
              this.renderStagePixelMap(false, true);
              this.drawQuadOverlay();
            })

          Text('梯形校正')
            .fontSize(12)
            .fontWeight(!this.quadModeActive ? FontWeight.Medium : FontWeight.Normal)
            .fontColor(!this.quadModeActive ? this.palette.onSeal : this.palette.inkSecond)
            .padding({ left: 12, right: 12, top: 6, bottom: 6 })
            .borderRadius(HARMONY_RADII.capsuleVp)
            .backgroundColor(!this.quadModeActive ? this.palette.seal : this.palette.grouped)
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.quadModeActive = false;
              this.renderStagePixelMap(false, true);
            })

          Blank()

          if (this.quadModeActive) {
            Text(this.quadPreviewRectified ? '调整四角' : '预览拉直')
              .fontSize(12)
              .fontWeight(FontWeight.Medium)
              .fontColor(this.quadPreviewRectified ? this.palette.onSeal : this.palette.seal)
              .padding({ left: 11, right: 11, top: 6, bottom: 6 })
              .borderRadius(HARMONY_RADII.capsuleVp)
              .backgroundColor(this.quadPreviewRectified ? this.palette.seal : this.palette.sealWash)
              .onClick(() => {
                ArtVennHaptics.trigger('toggle_on');
                this.quadPreviewRectified = !this.quadPreviewRectified;
                this.renderStagePixelMap(false, true);
                this.drawQuadOverlay();
              })
          }

          if (!isPerspectiveIdentity(this.store.recipe.perspective)) {
            Text('还原')
              .fontSize(12)
              .fontColor(this.palette.inkThird)
              .padding({ left: 4, top: 6, bottom: 6 })
              .onClick(() => {
                ArtVennHaptics.trigger('selection_tick');
                this.quadPreviewRectified = false;
                this.store.resetPerspective();
                this.renderStagePixelMap(false, true);
                this.drawQuadOverlay();
              })
          }
        }
        .width('100%')

        if (this.quadModeActive) {
          Text(
            this.quadPreviewRectified
              ? '已按四角坐标实时投影摆正，点击「调整四角」可继续微调边角。'
              : '直接拖动画面上的 4 个角点对准碑帖或纸面四角，再点击「预览拉直」查看矫正效果。'
          )
            .fontSize(12)
            .lineHeight(18)
            .fontColor(this.palette.inkSecond)
            .width('100%')
            .padding({ top: 4 })
        } else {
          VernierRulerDial({
            value: this.store.recipe.perspective.verticalKeystoneDeg,
            min: -30,
            max: 30,
            step: 1,
            majorEvery: 5,
            resetValue: 0,
            unitSuffix: '°',
            label: '仰俯校正',
            isDark: this.isDark,
            onDialStart: () => {
              this.store.beginContinuousEdit();
            },
            onChangeLive: (v: number) => {
              this.store.previewKeystone(v, this.store.recipe.perspective.horizontalKeystoneDeg);
              this.scheduleStageRender(true);
            },
            onCommit: () => {
              this.store.commitContinuousEdit();
              this.scheduleStageRender(false);
            }
          })

          VernierRulerDial({
            value: this.store.recipe.perspective.horizontalKeystoneDeg,
            min: -30,
            max: 30,
            step: 1,
            majorEvery: 5,
            resetValue: 0,
            unitSuffix: '°',
            label: '侧拍校正',
            isDark: this.isDark,
            onDialStart: () => {
              this.store.beginContinuousEdit();
            },
            onChangeLive: (hVal: number) => {
              this.store.previewKeystone(this.store.recipe.perspective.verticalKeystoneDeg, hVal);
              this.scheduleStageRender(true);
            },
            onCommit: () => {
              this.store.commitContinuousEdit();
              this.scheduleStageRender(false);
            }
          })
        }
      } else if (this.store.activeTool === 'light') {
        Scroll() {
          Row({ space: 10 }) {
            ForEach(LIGHT_CHANNELS.slice(), (ch: LightChannelMeta) => {
              Column({ space: 4 }) {
                Stack({ alignContent: Alignment.Center }) {
                  SymbolGlyph(ch.symbol)
                    .fontSize(18)
                    .fontColor([
                      this.selectedLightKey === ch.key
                        ? this.palette.onSeal
                        : (this.isLightModified(ch.key) ? this.palette.seal : this.palette.ink)
                    ])
                }
                .width(40)
                .height(40)
                .borderRadius(20)
                .backgroundColor(
                  this.selectedLightKey === ch.key
                    ? this.palette.seal
                    : (this.isLightModified(ch.key) ? this.palette.sealWash : this.palette.grouped)
                )

                Text(ch.label)
                  .fontSize(11)
                  .fontWeight(this.selectedLightKey === ch.key ? FontWeight.Medium : FontWeight.Normal)
                  .fontColor(this.selectedLightKey === ch.key ? this.palette.seal : this.palette.inkSecond)

                Row()
                  .width(4)
                  .height(4)
                  .borderRadius(2)
                  .backgroundColor(this.isLightModified(ch.key) ? this.palette.seal : Color.Transparent)
              }
              .width(48)
              .alignItems(HorizontalAlign.Center)
              .onClick(() => {
                ArtVennHaptics.trigger('selection_tick');
                if (this.selectedLightKey === ch.key && this.isLightModified(ch.key)) {
                  this.store.setLightValue(ch.key, 0);
                  this.rebuildLookThumbnails();
                } else {
                  this.selectedLightKey = ch.key;
                }
              })
            }, (ch: LightChannelMeta) => ch.key)
          }
        }
        .scrollable(ScrollDirection.Horizontal)
        .scrollBar(BarState.Off)
        .width('100%')

        VernierRulerDial({
          value: Math.round(this.lightValueOf(this.selectedLightKey) * 100),
          min: -100,
          max: 100,
          step: 1,
          majorEvery: 10,
          resetValue: 0,
          unitSuffix: '',
          label: `${LIGHT_CHANNELS.find((c: LightChannelMeta) => c.key === this.selectedLightKey)?.label ?? '光线'}（双击归零）`,
          isDark: this.isDark,
          onDialStart: () => {
            this.store.beginContinuousEdit();
          },
          onChangeLive: (v: number) => {
            this.store.previewLightValue(this.selectedLightKey, v / 100.0);
            this.scheduleStageRender(true);
          },
          onCommit: () => {
            this.store.commitContinuousEdit();
            this.scheduleStageRender(false);
            this.rebuildLookThumbnails();
          }
        })
      } else if (this.store.activeTool === 'look') {
        // Real miniature rendered thumbnails for all 6 calligraphic paper & rubbing looks!
        if (this.useSideBySideStudio) {
          Flex({ wrap: FlexWrap.Wrap, justifyContent: FlexAlign.SpaceBetween }) {
            ForEach(PHOTO_LOOK_OPTIONS.slice(), (opt: PhotoLookOption) => {
              Column({ space: 5 }) {
                Stack({ alignContent: Alignment.Center }) {
                  if (this.lookThumbVersion >= 0 && this.lookThumbMap.get(opt.id) !== undefined) {
                    Image(this.lookThumbMap.get(opt.id)!)
                      .width(68)
                      .height(74)
                      .objectFit(ImageFit.Cover)
                      .syncLoad(true)
                      .draggable(false)
                  } else {
                    Column()
                      .width(68)
                      .height(74)
                      .backgroundColor(this.palette.grouped)
                  }
                }
                .width(68)
                .height(74)
                .borderRadius(8)
                .clip(true)
                .border({
                  width: this.store.recipe.look === opt.id ? 2.0 : 0.6,
                  color: this.store.recipe.look === opt.id ? this.palette.seal : this.palette.borderRule
                })

                Text(this.lookDisplayLabel(opt))
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(12)
                  .fontWeight(this.store.recipe.look === opt.id ? FontWeight.Medium : FontWeight.Normal)
                  .fontColor(this.store.recipe.look === opt.id ? this.palette.seal : this.palette.inkSecond)
              }
              .width('31%')
              .margin({ bottom: 12 })
              .alignItems(HorizontalAlign.Center)
              .onClick(() => {
                ArtVennHaptics.trigger('selection_tick');
                this.store.setLook(opt.id);
              })
            }, (opt: PhotoLookOption) => `wide_${opt.id}_${this.lookThumbVersion}`)
          }
          .width('100%')
        } else {
          Scroll() {
            Row({ space: 8 }) {
              ForEach(PHOTO_LOOK_OPTIONS.slice(), (opt: PhotoLookOption) => {
                Column({ space: 5 }) {
                  Stack({ alignContent: Alignment.Center }) {
                    if (this.lookThumbVersion >= 0 && this.lookThumbMap.get(opt.id) !== undefined) {
                      Image(this.lookThumbMap.get(opt.id)!)
                        .width(54)
                        .height(62)
                        .objectFit(ImageFit.Cover)
                        .syncLoad(true)
                        .draggable(false)
                    } else {
                      Column()
                        .width(54)
                        .height(62)
                        .backgroundColor(this.palette.grouped)
                    }
                  }
                  .width(54)
                  .height(62)
                  .borderRadius(8)
                  .clip(true)
                  .border({
                    width: this.store.recipe.look === opt.id ? 2.0 : 0.6,
                    color: this.store.recipe.look === opt.id ? this.palette.seal : this.palette.borderRule
                  })

                  Text(this.lookDisplayLabel(opt))
                    .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                    .fontSize(11.5)
                    .fontWeight(this.store.recipe.look === opt.id ? FontWeight.Medium : FontWeight.Normal)
                    .fontColor(this.store.recipe.look === opt.id ? this.palette.seal : this.palette.inkSecond)
                }
                .alignItems(HorizontalAlign.Center)
                .onClick(() => {
                  ArtVennHaptics.trigger('selection_tick');
                  this.store.setLook(opt.id);
                })
              }, (opt: PhotoLookOption) => `${opt.id}_${this.lookThumbVersion}`)
            }
          }
          .scrollable(ScrollDirection.Horizontal)
          .scrollBar(BarState.Off)
          .width('100%')
        }

        if (this.store.recipe.look !== 'original') {
          VernierRulerDial({
            value: Math.round(resolveLookStrength(this.store.recipe) * 100),
            min: 0,
            max: 100,
            step: 1,
            majorEvery: 10,
            resetValue: 100,
            unitSuffix: '%',
            label: '纸拓强度',
            isDark: this.isDark,
            onDialStart: () => {
              this.store.beginContinuousEdit();
            },
            onChangeLive: (v: number) => {
              this.store.previewLookStrength(v / 100.0);
              this.scheduleStageRender(true);
            },
            onCommit: () => {
              this.store.commitContinuousEdit();
              this.scheduleStageRender(false);
            }
          })
        }
      } else {
        // Framing (`封面`): live dual Discover & 3:4 Shelf previews + direct focal control
        Row({ space: 14 }) {
          Row({ space: 10 }) {
            Column({ space: 4 }) {
              Stack() {
                if (this.stagePixelMap !== undefined) {
                  Image(this.stagePixelMap)
                    .width('100%')
                    .height('100%')
                    .objectFit(resolveEffectiveFeedFraming(this.store.recipe).fit === 'cover' ? ImageFit.Cover : ImageFit.Contain)
                    .translate({
                      x: 0,
                      y: resolveEffectiveFeedFraming(this.store.recipe).fit === 'cover'
                        ? ((0.5 - (resolveEffectiveFeedFraming(this.store.recipe).y ?? 0.5)) * 18)
                        : 0
                    })
                }
              }
              .width(54)
              .height(62)
              .borderRadius(6)
              .clip(true)
              .backgroundColor(this.palette.mat)
              .border({ width: 0.7, color: this.palette.borderRule })
              Text('发现').fontSize(10).fontColor(this.palette.inkThird)
            }
            .alignItems(HorizontalAlign.Center)

            Column({ space: 4 }) {
              Stack() {
                if (this.stagePixelMap !== undefined) {
                  Image(this.stagePixelMap)
                    .width('100%')
                    .height('100%')
                    .objectFit(ImageFit.Cover)
                    .translate({
                      x: 0,
                      y: resolveEffectiveFeedFraming(this.store.recipe).fit === 'cover'
                        ? ((0.5 - (resolveEffectiveFeedFraming(this.store.recipe).y ?? 0.5)) * 18)
                        : 0
                    })
                }
              }
              .width(48)
              .height(64)
              .borderRadius(6)
              .clip(true)
              .backgroundColor(this.palette.mat)
              .border({ width: 1.0, color: this.palette.seal })
              Text('书架 3:4').fontSize(10).fontColor(this.palette.seal)
            }
            .alignItems(HorizontalAlign.Center)
          }

          Column({ space: 8 }) {
            Row({ space: 8 }) {
              Text('整张留白')
                .fontSize(12)
                .fontWeight(resolveEffectiveFeedFraming(this.store.recipe).fit === 'contain' ? FontWeight.Medium : FontWeight.Normal)
                .fontColor(resolveEffectiveFeedFraming(this.store.recipe).fit === 'contain' ? this.palette.onSeal : this.palette.ink)
                .padding({ left: 12, right: 12, top: 7, bottom: 7 })
                .borderRadius(HARMONY_RADII.capsuleVp)
                .backgroundColor(resolveEffectiveFeedFraming(this.store.recipe).fit === 'contain' ? this.palette.seal : this.palette.grouped)
                .onClick(() => {
                  ArtVennHaptics.trigger('selection_tick');
                  this.store.setFeedFraming({ fit: 'contain' });
                })

              Text('局部裁切')
                .fontSize(12)
                .fontWeight(resolveEffectiveFeedFraming(this.store.recipe).fit === 'cover' ? FontWeight.Medium : FontWeight.Normal)
                .fontColor(resolveEffectiveFeedFraming(this.store.recipe).fit === 'cover' ? this.palette.onSeal : this.palette.ink)
                .padding({ left: 12, right: 12, top: 7, bottom: 7 })
                .borderRadius(HARMONY_RADII.capsuleVp)
                .backgroundColor(resolveEffectiveFeedFraming(this.store.recipe).fit === 'cover' ? this.palette.seal : this.palette.grouped)
                .onClick(() => {
                  ArtVennHaptics.trigger('selection_tick');
                  this.store.setFeedFraming({ fit: 'cover', y: 0.5 });
                })
            }

            if (resolveEffectiveFeedFraming(this.store.recipe).fit === 'cover') {
              VernierRulerDial({
                value: Math.round((resolveEffectiveFeedFraming(this.store.recipe).y ?? 0.5) * 100),
                min: 0,
                max: 100,
                step: 1,
                majorEvery: 10,
                resetValue: 50,
                unitSuffix: '%',
                label: '垂直重心',
                isDark: this.isDark,
                onDialStart: () => {
                  this.store.beginContinuousEdit();
                },
                onChangeLive: (v: number) => {
                  this.store.previewFeedFraming({ fit: 'cover', y: v / 100.0 });
                },
                onCommit: () => {
                  this.store.commitContinuousEdit();
                }
              })
            } else {
              Text('完整呈现立轴或长卷全貌，四周留出素宣衬底。')
                .fontSize(11)
                .lineHeight(17)
                .fontColor(this.palette.inkThird)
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
        Column({ space: 3 }) {
          SymbolGlyph(tool.symbol)
            .fontSize(16)
            .fontColor([this.store.activeTool === tool.id ? this.palette.seal : this.palette.inkSecond])
          Text(tool.label)
            .fontSize(11)
            .fontWeight(this.store.activeTool === tool.id ? FontWeight.Medium : FontWeight.Normal)
            .fontColor(this.store.activeTool === tool.id ? this.palette.ink : this.palette.inkSecond)
          Column()
            .width(16)
            .height(2.5)
            .borderRadius(1.25)
            .backgroundColor(this.store.activeTool === tool.id ? this.palette.seal : Color.Transparent)
        }
        .layoutWeight(1)
        .height(50)
        .justifyContent(FlexAlign.Center)
        .alignItems(HorizontalAlign.Center)
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.store.activeTool = tool.id;
        })
      }, (tool: StudioToolMeta) => tool.id)
    }
    .width('94%')
    .height(54)
    .borderRadius(27)
    .backgroundColor(this.palette.grouped)
    .border({ width: 0.5, color: this.palette.borderRule })
  }

  build() {
    Column() {
      // Studio Top Bar: ✕ | Undo / Redo icons + 还原 | 完成
      Row({ space: 10 }) {
        HdsCircularIconButton({
          symbol: $r('sys.symbol.xmark'),
          label: '取消修图',
          isDark: true,
          onTap: () => {
            this.onCancel();
          }
        })

        Row({ space: 6 }) {
          Row() {
            SymbolGlyph($r('sys.symbol.arrowshape_turn_up_left'))
              .fontSize(16)
              .fontColor([this.store.canUndo() ? '#F4F0E6' : '#5E584F'])
          }
          .width(36)
          .height(36)
          .borderRadius(18)
          .justifyContent(FlexAlign.Center)
          .backgroundColor(this.store.canUndo() ? '#2C2925' : Color.Transparent)
          .onClick(() => {
            if (this.store.undo()) {
              ArtVennHaptics.trigger('selection_tick');
              this.rebuildLookThumbnails();
            }
          })

          Row() {
            SymbolGlyph($r('sys.symbol.arrowshape_turn_up_right'))
              .fontSize(16)
              .fontColor([this.store.canRedo() ? '#F4F0E6' : '#5E584F'])
          }
          .width(36)
          .height(36)
          .borderRadius(18)
          .justifyContent(FlexAlign.Center)
          .backgroundColor(this.store.canRedo() ? '#2C2925' : Color.Transparent)
          .onClick(() => {
            if (this.store.redo()) {
              ArtVennHaptics.trigger('selection_tick');
              this.rebuildLookThumbnails();
            }
          })

          if (this.store.isEdited()) {
            Text('还原')
              .fontSize(12)
              .fontColor('#E28A6F')
              .padding({ left: 10, right: 10, top: 6, bottom: 6 })
              .borderRadius(HARMONY_RADII.capsuleVp)
              .backgroundColor('#332E29')
              .onClick(() => {
                ArtVennHaptics.trigger('selection_tick');
                this.quadPreviewRectified = false;
                this.store.resetAll();
                this.rebuildLookThumbnails();
              })
          }
        }
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)

        Button('完成')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.seal)
          .fontColor(this.palette.onSeal)
          .height(34)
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
        bottom: 6
      })
      .backgroundColor('#171613')

      if (ART_VENN_ADAPTIVE.isHoverMode) {
        Column({ space: 0 }) {
          Column() {
            this.LiveCanvasStage()
          }
          .width('100%')
          .height(
            ART_VENN_ADAPTIVE.hoverUpperHeightVp > 0
              ? Math.max(120, ART_VENN_ADAPTIVE.hoverUpperHeightVp - ART_VENN_WINDOW_INSETS.topBarPadVp - 52)
              : '46%'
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
              .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 8 })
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
        }
        .width('100%')
        .layoutWeight(1)
      } else if (this.useSideBySideStudio) {
        Row({ space: 0 }) {
          Column() {
            this.StageQuickActionRow()
            this.LiveCanvasStage()
          }
          .layoutWeight(60)
          .height('100%')
          .backgroundColor('#171613')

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
              .width('100%')
              .padding({
                left: 16,
                right: 16,
                top: 8,
                bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 20
              })
            }
            .align(Alignment.Top)
            .edgeEffect(EdgeEffect.Spring)
            .scrollBar(BarState.Off)
            .layoutWeight(1)
            .width('100%')
          }
          .layoutWeight(40)
          .height('100%')
          .backgroundColor(this.palette.paper)
        }
        .width('100%')
        .layoutWeight(1)
      } else {
        Column({ space: 0 }) {
          this.StageQuickActionRow()
          this.LiveCanvasStage()

          Column({ space: 10 }) {
            Column() {
              this.ActiveToolControlsBody()
            }
            .width('100%')
            .constraintSize({ minHeight: 146, maxHeight: 196 })
            .justifyContent(FlexAlign.Center)
            .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 10, bottom: 2 })

            Column() {
              this.ToolCapsuleBar()
            }
            .width('100%')
            .alignItems(HorizontalAlign.Center)
            .margin({ bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 8 })
          }
          .width('100%')
          .backgroundColor(this.palette.paper)
          .border({ width: { top: 0.6 }, color: this.palette.borderRule })
        }
        .width('100%')
        .layoutWeight(1)
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#171613')
    .onAreaChange((_oldArea: Area, newArea: Area) => {
      const w = Number(newArea.width);
      if (Number.isFinite(w) && w > 180 && Math.abs(w - this.measuredWidthVp) >= 1) {
        this.measuredWidthVp = w;
      }
    })
  }
}
