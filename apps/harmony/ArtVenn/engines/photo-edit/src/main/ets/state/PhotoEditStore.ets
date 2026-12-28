import { MediaCrop, PublishingFeedFraming } from '@artvenn/core-model';
import {
  CropAspectPreset,
  DEFAULT_LIGHT_TONE,
  DEFAULT_PHOTO_EDIT_RECIPE,
  IDENTITY_PERSPECTIVE_QUAD,
  LightToneAdjustments,
  NormalizedPoint,
  PerspectiveQuad,
  PhotoEditRecipe,
  PhotoLookPreset,
  clampSignedUnit,
  clampUnit,
  computeAspectCrop,
  isLightToneIdentity,
  isPerspectiveIdentity,
  sanitizeCropRect
} from '../model/PhotoEditRecipe';
import { isConvexNonCrossedQuad } from '../pipeline/HomographyWarp';
import {
  PhotoRgbaFrame,
  buildSampleCalligraphyFrame
} from '../pipeline/PhotoEditPipeline';

export type PhotoEditToolTab = 'crop' | 'perspective' | 'light' | 'look' | 'framing';

const MAX_UNDO_HISTORY: number = 20;

/**
 * `@ObservedV2` state store for ArtVenn's native PhotoEdit studio with a
 * 20-step Undo/Redo history stack, 4-corner crop, keystone perspective,
 * 7 lighting sliders, 6 calligraphic paper/rubbing looks, `#341` feed framing,
 * and independent cover framing.
 */
@ObservedV2
export class PhotoEditStore {
  @Trace itemKey: string = '';
  @Trace sourceFrame: PhotoRgbaFrame = buildSampleCalligraphyFrame();
  @Trace recipe: PhotoEditRecipe = DEFAULT_PHOTO_EDIT_RECIPE;
  @Trace activeTool: PhotoEditToolTab = 'crop';
  @Trace undoDepth: number = 0;
  @Trace redoDepth: number = 0;
  @Trace coverMode: boolean = false;

  private undoStack: PhotoEditRecipe[] = [];
  private redoStack: PhotoEditRecipe[] = [];

  openForItem(itemKey: string, frame: PhotoRgbaFrame, initialRecipe: PhotoEditRecipe, coverMode: boolean = false): void {
    this.itemKey = itemKey;
    this.sourceFrame = frame;
    this.recipe = initialRecipe;
    this.activeTool = coverMode ? 'framing' : 'crop';
    this.coverMode = coverMode;
    this.undoStack = [];
    this.redoStack = [];
    this.undoDepth = 0;
    this.redoDepth = 0;
  }

  private commitRecipe(next: PhotoEditRecipe): void {
    this.undoStack.push(this.recipe);
    if (this.undoStack.length > MAX_UNDO_HISTORY) {
      this.undoStack.shift();
    }
    this.redoStack = [];
    this.recipe = next;
    this.undoDepth = this.undoStack.length;
    this.redoDepth = 0;
  }

  canUndo(): boolean {
    return this.undoDepth > 0;
  }

  canRedo(): boolean {
    return this.redoDepth > 0;
  }

  undo(): boolean {
    if (this.undoStack.length === 0) {
      return false;
    }
    const prev = this.undoStack.pop();
    if (prev === undefined) {
      return false;
    }
    this.redoStack.push(this.recipe);
    this.recipe = prev;
    this.undoDepth = this.undoStack.length;
    this.redoDepth = this.redoStack.length;
    return true;
  }

  redo(): boolean {
    if (this.redoStack.length === 0) {
      return false;
    }
    const next = this.redoStack.pop();
    if (next === undefined) {
      return false;
    }
    this.undoStack.push(this.recipe);
    this.recipe = next;
    this.undoDepth = this.undoStack.length;
    this.redoDepth = this.redoStack.length;
    return true;
  }

  private isRecipeDefault(r: PhotoEditRecipe): boolean {
    return (
      r.rotationQuarterTurns === 0 &&
      Math.abs(r.straightenDeg) < 1e-4 &&
      r.crop === null &&
      r.aspectPreset === 'free' &&
      isPerspectiveIdentity(r.perspective) &&
      isLightToneIdentity(r.light) &&
      r.look === 'original' &&
      r.feedFraming === undefined &&
      r.coverCrop === null
    );
  }

  private rotateRectClockwise90(r: MediaCrop): MediaCrop {
    return sanitizeCropRect({
      x: 1 - (r.y + r.height),
      y: r.x,
      width: r.height,
      height: r.width
    });
  }

  private rotatePointClockwise90(pt: NormalizedPoint): NormalizedPoint {
    return { x: clampUnit(1 - pt.y), y: clampUnit(pt.x) };
  }

  private rotatePerspectiveClockwise90(q: PerspectiveQuad): PerspectiveQuad {
    if (isPerspectiveIdentity(q)) {
      return q;
    }
    return {
      topLeft: this.rotatePointClockwise90(q.bottomLeft),
      topRight: this.rotatePointClockwise90(q.topLeft),
      bottomRight: this.rotatePointClockwise90(q.topRight),
      bottomLeft: this.rotatePointClockwise90(q.bottomRight),
      verticalKeystoneDeg: Math.max(-45, Math.min(45, q.horizontalKeystoneDeg)),
      horizontalKeystoneDeg: Math.max(-45, Math.min(45, -q.verticalKeystoneDeg))
    };
  }

  resetAll(): void {
    if (this.isRecipeDefault(this.recipe)) {
      return;
    }
    this.commitRecipe(DEFAULT_PHOTO_EDIT_RECIPE);
  }

  applySmartStraighten(enabled: boolean): void {
    const prev = this.recipe.perspective;
    const nextPerspective: PerspectiveQuad = enabled
      ? {
          topLeft: prev.topLeft,
          topRight: prev.topRight,
          bottomRight: prev.bottomRight,
          bottomLeft: prev.bottomLeft,
          verticalKeystoneDeg: -4,
          horizontalKeystoneDeg: 0
        }
      : IDENTITY_PERSPECTIVE_QUAD;
    this.commitRecipe({
      rotationQuarterTurns: this.recipe.rotationQuarterTurns,
      straightenDeg: enabled ? -1.5 : 0,
      crop: this.recipe.crop,
      aspectPreset: this.recipe.aspectPreset,
      perspective: nextPerspective,
      light: this.recipe.light,
      look: this.recipe.look,
      feedFraming: this.recipe.feedFraming,
      coverCrop: this.recipe.coverCrop
    });
  }

  rotateClockwise90(): void {
    const nextTurns = ((this.recipe.rotationQuarterTurns + 1) % 4) as 0 | 1 | 2 | 3;
    const swapped = nextTurns === 1 || nextTurns === 3;
    const effW = swapped ? this.sourceFrame.height : this.sourceFrame.width;
    const effH = swapped ? this.sourceFrame.width : this.sourceFrame.height;
    const nextCrop = this.recipe.aspectPreset !== 'free'
      ? computeAspectCrop(effW, effH, this.recipe.aspectPreset)
      : (this.recipe.crop !== null ? this.rotateRectClockwise90(this.recipe.crop) : null);
    const nextCoverCrop = this.recipe.coverCrop !== null ? this.rotateRectClockwise90(this.recipe.coverCrop) : null;
    this.commitRecipe({
      rotationQuarterTurns: nextTurns,
      straightenDeg: this.recipe.straightenDeg,
      crop: nextCrop,
      aspectPreset: this.recipe.aspectPreset,
      perspective: this.rotatePerspectiveClockwise90(this.recipe.perspective),
      light: this.recipe.light,
      look: this.recipe.look,
      feedFraming: this.recipe.feedFraming,
      coverCrop: nextCoverCrop
    });
  }

  setStraightenDeg(deg: number): void {
    if (!Number.isFinite(deg)) {
      return;
    }
    const clamped = Math.max(-45, Math.min(45, deg));
    this.commitRecipe({
      rotationQuarterTurns: this.recipe.rotationQuarterTurns,
      straightenDeg: clamped,
      crop: this.recipe.crop,
      aspectPreset: this.recipe.aspectPreset,
      perspective: this.recipe.perspective,
      light: this.recipe.light,
      look: this.recipe.look,
      feedFraming: this.recipe.feedFraming,
      coverCrop: this.recipe.coverCrop
    });
  }

  setAspectPreset(preset: CropAspectPreset): void {
    const swapped = this.recipe.rotationQuarterTurns === 1 || this.recipe.rotationQuarterTurns === 3;
    const effW = swapped ? this.sourceFrame.height : this.sourceFrame.width;
    const effH = swapped ? this.sourceFrame.width : this.sourceFrame.height;
    const crop = computeAspectCrop(effW, effH, preset);
    this.commitRecipe({
      rotationQuarterTurns: this.recipe.rotationQuarterTurns,
      straightenDeg: this.recipe.straightenDeg,
      crop,
      aspectPreset: preset,
      perspective: this.recipe.perspective,
      light: this.recipe.light,
      look: this.recipe.look,
      feedFraming: this.recipe.feedFraming,
      coverCrop: this.recipe.coverCrop
    });
  }

  setFreeCrop(crop: MediaCrop | null): void {
    this.commitRecipe({
      rotationQuarterTurns: this.recipe.rotationQuarterTurns,
      straightenDeg: this.recipe.straightenDeg,
      crop: crop !== null ? sanitizeCropRect(crop) : null,
      aspectPreset: 'free',
      perspective: this.recipe.perspective,
      light: this.recipe.light,
      look: this.recipe.look,
      feedFraming: this.recipe.feedFraming,
      coverCrop: this.recipe.coverCrop
    });
  }

  setKeystone(verticalDeg: number, horizontalDeg: number): void {
    if (!Number.isFinite(verticalDeg) || !Number.isFinite(horizontalDeg)) {
      return;
    }
    const prev = this.recipe.perspective;
    const nextQuad: PerspectiveQuad = {
      topLeft: prev.topLeft,
      topRight: prev.topRight,
      bottomRight: prev.bottomRight,
      bottomLeft: prev.bottomLeft,
      verticalKeystoneDeg: Math.max(-45, Math.min(45, verticalDeg)),
      horizontalKeystoneDeg: Math.max(-45, Math.min(45, horizontalDeg))
    };
    this.commitRecipe({
      rotationQuarterTurns: this.recipe.rotationQuarterTurns,
      straightenDeg: this.recipe.straightenDeg,
      crop: this.recipe.crop,
      aspectPreset: this.recipe.aspectPreset,
      perspective: nextQuad,
      light: this.recipe.light,
      look: this.recipe.look,
      feedFraming: this.recipe.feedFraming,
      coverCrop: this.recipe.coverCrop
    });
  }

  setPerspectiveCorner(corner: 'tl' | 'tr' | 'br' | 'bl', pt: NormalizedPoint): void {
    const prev = this.recipe.perspective;
    const safePt: NormalizedPoint = { x: clampUnit(pt.x), y: clampUnit(pt.y) };
    const nextQuad: PerspectiveQuad = {
      topLeft: corner === 'tl' ? safePt : prev.topLeft,
      topRight: corner === 'tr' ? safePt : prev.topRight,
      bottomRight: corner === 'br' ? safePt : prev.bottomRight,
      bottomLeft: corner === 'bl' ? safePt : prev.bottomLeft,
      verticalKeystoneDeg: prev.verticalKeystoneDeg,
      horizontalKeystoneDeg: prev.horizontalKeystoneDeg
    };
    if (!isConvexNonCrossedQuad([nextQuad.topLeft, nextQuad.topRight, nextQuad.bottomRight, nextQuad.bottomLeft])) {
      return;
    }
    this.commitRecipe({
      rotationQuarterTurns: this.recipe.rotationQuarterTurns,
      straightenDeg: this.recipe.straightenDeg,
      crop: this.recipe.crop,
      aspectPreset: this.recipe.aspectPreset,
      perspective: nextQuad,
      light: this.recipe.light,
      look: this.recipe.look,
      feedFraming: this.recipe.feedFraming,
      coverCrop: this.recipe.coverCrop
    });
  }

  resetPerspective(): void {
    this.commitRecipe({
      rotationQuarterTurns: this.recipe.rotationQuarterTurns,
      straightenDeg: this.recipe.straightenDeg,
      crop: this.recipe.crop,
      aspectPreset: this.recipe.aspectPreset,
      perspective: IDENTITY_PERSPECTIVE_QUAD,
      light: this.recipe.light,
      look: this.recipe.look,
      feedFraming: this.recipe.feedFraming,
      coverCrop: this.recipe.coverCrop
    });
  }

  setLightValue(
    key: 'exposure' | 'brilliance' | 'highlights' | 'shadows' | 'contrast' | 'brightness' | 'blackPoint',
    value: number
  ): void {
    const clamped = clampSignedUnit(value);
    const prev = this.recipe.light;
    const nextLight: LightToneAdjustments = {
      exposure: key === 'exposure' ? clamped : prev.exposure,
      brilliance: key === 'brilliance' ? clamped : prev.brilliance,
      highlights: key === 'highlights' ? clamped : prev.highlights,
      shadows: key === 'shadows' ? clamped : prev.shadows,
      contrast: key === 'contrast' ? clamped : prev.contrast,
      brightness: key === 'brightness' ? clamped : prev.brightness,
      blackPoint: key === 'blackPoint' ? clamped : prev.blackPoint
    };
    this.commitRecipe({
      rotationQuarterTurns: this.recipe.rotationQuarterTurns,
      straightenDeg: this.recipe.straightenDeg,
      crop: this.recipe.crop,
      aspectPreset: this.recipe.aspectPreset,
      perspective: this.recipe.perspective,
      light: nextLight,
      look: this.recipe.look,
      feedFraming: this.recipe.feedFraming,
      coverCrop: this.recipe.coverCrop
    });
  }

  resetLight(): void {
    this.commitRecipe({
      rotationQuarterTurns: this.recipe.rotationQuarterTurns,
      straightenDeg: this.recipe.straightenDeg,
      crop: this.recipe.crop,
      aspectPreset: this.recipe.aspectPreset,
      perspective: this.recipe.perspective,
      light: DEFAULT_LIGHT_TONE,
      look: this.recipe.look,
      feedFraming: this.recipe.feedFraming,
      coverCrop: this.recipe.coverCrop
    });
  }

  setLook(look: PhotoLookPreset): void {
    this.commitRecipe({
      rotationQuarterTurns: this.recipe.rotationQuarterTurns,
      straightenDeg: this.recipe.straightenDeg,
      crop: this.recipe.crop,
      aspectPreset: this.recipe.aspectPreset,
      perspective: this.recipe.perspective,
      light: this.recipe.light,
      look,
      feedFraming: this.recipe.feedFraming,
      coverCrop: this.recipe.coverCrop
    });
  }

  setFeedFraming(framing: PublishingFeedFraming | undefined): void {
    this.commitRecipe({
      rotationQuarterTurns: this.recipe.rotationQuarterTurns,
      straightenDeg: this.recipe.straightenDeg,
      crop: this.recipe.crop,
      aspectPreset: this.recipe.aspectPreset,
      perspective: this.recipe.perspective,
      light: this.recipe.light,
      look: this.recipe.look,
      feedFraming: framing,
      coverCrop: this.recipe.coverCrop
    });
  }

  setCoverCrop(crop: MediaCrop | null): void {
    this.commitRecipe({
      rotationQuarterTurns: this.recipe.rotationQuarterTurns,
      straightenDeg: this.recipe.straightenDeg,
      crop: this.recipe.crop,
      aspectPreset: this.recipe.aspectPreset,
      perspective: this.recipe.perspective,
      light: this.recipe.light,
      look: this.recipe.look,
      feedFraming: this.recipe.feedFraming,
      coverCrop: crop !== null ? sanitizeCropRect(crop) : null
    });
  }
}
