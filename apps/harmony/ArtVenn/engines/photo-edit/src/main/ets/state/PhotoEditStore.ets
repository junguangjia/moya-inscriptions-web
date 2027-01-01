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
  resolveLookStrength,
  sanitizeCropRect
} from '../model/PhotoEditRecipe';
import { isConvexNonCrossedQuad } from '../pipeline/HomographyWarp';
import {
  PhotoRgbaFrame,
  buildSampleCalligraphyFrame,
  estimateAutoStraightenAngle
} from '../pipeline/PhotoEditPipeline';

export type PhotoEditToolTab = 'crop' | 'perspective' | 'light' | 'look' | 'framing';
export type PhotoLightChannelKey =
  | 'exposure'
  | 'brilliance'
  | 'highlights'
  | 'shadows'
  | 'contrast'
  | 'brightness'
  | 'blackPoint';

const MAX_UNDO_HISTORY: number = 20;

/**
 * `@ObservedV2` state store for ArtVenn's native PhotoEdit studio with a
 * 20-step Undo/Redo history stack, continuous live-drag gesture batching,
 * 4-corner crop, keystone perspective, 7 lighting channels, 6 calligraphic
 * paper/rubbing looks with adjustable strength, `#341` feed framing, and
 * independent cover framing.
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
  private continuousBeforeSnapshot: PhotoEditRecipe | undefined = undefined;

  openForItem(itemKey: string, frame: PhotoRgbaFrame, initialRecipe: PhotoEditRecipe, coverMode: boolean = false): void {
    this.itemKey = itemKey;
    this.sourceFrame = frame;
    this.recipe = initialRecipe;
    this.activeTool = coverMode ? 'framing' : 'crop';
    this.coverMode = coverMode;
    this.undoStack = [];
    this.redoStack = [];
    this.continuousBeforeSnapshot = undefined;
    this.undoDepth = 0;
    this.redoDepth = 0;
  }

  private withRecipe(
    overrides: Partial<PhotoEditRecipe>
  ): PhotoEditRecipe {
    const r = this.recipe;
    return {
      rotationQuarterTurns: overrides.rotationQuarterTurns !== undefined ? overrides.rotationQuarterTurns : r.rotationQuarterTurns,
      straightenDeg: overrides.straightenDeg !== undefined ? overrides.straightenDeg : r.straightenDeg,
      crop: overrides.crop !== undefined ? overrides.crop : r.crop,
      aspectPreset: overrides.aspectPreset !== undefined ? overrides.aspectPreset : r.aspectPreset,
      perspective: overrides.perspective !== undefined ? overrides.perspective : r.perspective,
      light: overrides.light !== undefined ? overrides.light : r.light,
      look: overrides.look !== undefined ? overrides.look : r.look,
      lookStrength: overrides.lookStrength !== undefined ? overrides.lookStrength : resolveLookStrength(r),
      feedFraming: overrides.feedFraming !== undefined ? overrides.feedFraming : r.feedFraming,
      coverCrop: overrides.coverCrop !== undefined ? overrides.coverCrop : r.coverCrop
    };
  }

  private commitRecipe(next: PhotoEditRecipe): void {
    this.continuousBeforeSnapshot = undefined;
    this.undoStack.push(this.recipe);
    if (this.undoStack.length > MAX_UNDO_HISTORY) {
      this.undoStack.shift();
    }
    this.redoStack = [];
    this.recipe = next;
    this.undoDepth = this.undoStack.length;
    this.redoDepth = 0;
  }

  /** Starts a continuous drag gesture that commits ONE clean undo step on release. */
  beginContinuousEdit(): void {
    if (this.continuousBeforeSnapshot === undefined) {
      this.continuousBeforeSnapshot = this.recipe;
    }
  }

  /** Applies a live recipe preview during drag without flooding the 20-step undo history. */
  previewRecipeLive(next: PhotoEditRecipe): void {
    if (this.continuousBeforeSnapshot === undefined) {
      this.continuousBeforeSnapshot = this.recipe;
    }
    this.recipe = next;
  }

  /** Commits the current live drag state as a single clean undo history entry. */
  commitContinuousEdit(): void {
    const before = this.continuousBeforeSnapshot;
    this.continuousBeforeSnapshot = undefined;
    if (before === undefined || before === this.recipe) {
      return;
    }
    this.undoStack.push(before);
    if (this.undoStack.length > MAX_UNDO_HISTORY) {
      this.undoStack.shift();
    }
    this.redoStack = [];
    this.undoDepth = this.undoStack.length;
    this.redoDepth = 0;
  }

  /** Restores the recipe snapshot captured before an interrupted drag gesture. */
  cancelContinuousEdit(): void {
    const before = this.continuousBeforeSnapshot;
    this.continuousBeforeSnapshot = undefined;
    if (before !== undefined) {
      this.recipe = before;
    }
  }

  canUndo(): boolean {
    return this.undoDepth > 0;
  }

  canRedo(): boolean {
    return this.redoDepth > 0;
  }

  isEdited(): boolean {
    return !this.isRecipeDefault(this.recipe);
  }

  undo(): boolean {
    this.continuousBeforeSnapshot = undefined;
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
    this.continuousBeforeSnapshot = undefined;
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
      (r.look === 'original' || resolveLookStrength(r) < 1e-4) &&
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
    this.commitRecipe(this.withRecipe({
      straightenDeg: enabled ? -1.5 : 0,
      perspective: nextPerspective
    }));
  }

  /**
   * Analyzes real image Sobel edge orientations to level tilted calligraphy photographs
   * automatically (`-12°..+12°`), toggling cleanly back to `0°` on a second tap.
   */
  applyAutoLevel(): number {
    if (Math.abs(this.recipe.straightenDeg) > 0.05) {
      this.setStraightenDeg(0);
      return 0;
    }
    const detected = estimateAutoStraightenAngle(this.sourceFrame);
    if (Math.abs(detected) >= 0.5) {
      this.setStraightenDeg(detected);
      return detected;
    }
    return 0;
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
    this.commitRecipe(this.withRecipe({
      rotationQuarterTurns: nextTurns,
      crop: nextCrop,
      perspective: this.rotatePerspectiveClockwise90(this.recipe.perspective),
      coverCrop: nextCoverCrop
    }));
  }

  private buildStraightenRecipe(deg: number): PhotoEditRecipe | undefined {
    if (!Number.isFinite(deg)) {
      return undefined;
    }
    const clamped = Math.max(-45, Math.min(45, Math.round(deg * 10) / 10));
    return this.withRecipe({ straightenDeg: clamped });
  }

  previewStraightenDeg(deg: number): void {
    const next = this.buildStraightenRecipe(deg);
    if (next !== undefined) {
      this.previewRecipeLive(next);
    }
  }

  setStraightenDeg(deg: number): void {
    const next = this.buildStraightenRecipe(deg);
    if (next !== undefined) {
      this.commitRecipe(next);
    }
  }

  setAspectPreset(preset: CropAspectPreset): void {
    const swapped = this.recipe.rotationQuarterTurns === 1 || this.recipe.rotationQuarterTurns === 3;
    const effW = swapped ? this.sourceFrame.height : this.sourceFrame.width;
    const effH = swapped ? this.sourceFrame.width : this.sourceFrame.height;
    const crop = computeAspectCrop(effW, effH, preset);
    this.commitRecipe(this.withRecipe({
      crop,
      aspectPreset: preset
    }));
  }

  setFreeCrop(crop: MediaCrop | null): void {
    this.commitRecipe(this.withRecipe({
      crop: crop !== null ? sanitizeCropRect(crop) : null,
      aspectPreset: 'free'
    }));
  }

  previewCropKeepingPreset(crop: MediaCrop | null): void {
    this.previewRecipeLive(this.withRecipe({
      crop: crop !== null ? sanitizeCropRect(crop) : null
    }));
  }

  setCropKeepingPreset(crop: MediaCrop | null): void {
    this.commitRecipe(this.withRecipe({
      crop: crop !== null ? sanitizeCropRect(crop) : null
    }));
  }

  private buildKeystoneRecipe(verticalDeg: number, horizontalDeg: number): PhotoEditRecipe | undefined {
    if (!Number.isFinite(verticalDeg) || !Number.isFinite(horizontalDeg)) {
      return undefined;
    }
    const prev = this.recipe.perspective;
    const nextQuad: PerspectiveQuad = {
      topLeft: prev.topLeft,
      topRight: prev.topRight,
      bottomRight: prev.bottomRight,
      bottomLeft: prev.bottomLeft,
      verticalKeystoneDeg: Math.max(-45, Math.min(45, Math.round(verticalDeg * 10) / 10)),
      horizontalKeystoneDeg: Math.max(-45, Math.min(45, Math.round(horizontalDeg * 10) / 10))
    };
    return this.withRecipe({ perspective: nextQuad });
  }

  previewKeystone(verticalDeg: number, horizontalDeg: number): void {
    const next = this.buildKeystoneRecipe(verticalDeg, horizontalDeg);
    if (next !== undefined) {
      this.previewRecipeLive(next);
    }
  }

  setKeystone(verticalDeg: number, horizontalDeg: number): void {
    const next = this.buildKeystoneRecipe(verticalDeg, horizontalDeg);
    if (next !== undefined) {
      this.commitRecipe(next);
    }
  }

  private buildCornerRecipe(corner: 'tl' | 'tr' | 'br' | 'bl', pt: NormalizedPoint): PhotoEditRecipe | undefined {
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
      return undefined;
    }
    return this.withRecipe({ perspective: nextQuad });
  }

  previewPerspectiveCorner(corner: 'tl' | 'tr' | 'br' | 'bl', pt: NormalizedPoint): boolean {
    const next = this.buildCornerRecipe(corner, pt);
    if (next === undefined) {
      return false;
    }
    this.previewRecipeLive(next);
    return true;
  }

  setPerspectiveCorner(corner: 'tl' | 'tr' | 'br' | 'bl', pt: NormalizedPoint): void {
    const next = this.buildCornerRecipe(corner, pt);
    if (next !== undefined) {
      this.commitRecipe(next);
    }
  }

  resetPerspective(): void {
    this.commitRecipe(this.withRecipe({ perspective: IDENTITY_PERSPECTIVE_QUAD }));
  }

  private buildLightRecipe(key: PhotoLightChannelKey, value: number): PhotoEditRecipe {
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
    return this.withRecipe({ light: nextLight });
  }

  previewLightValue(key: PhotoLightChannelKey, value: number): void {
    this.previewRecipeLive(this.buildLightRecipe(key, value));
  }

  setLightValue(key: PhotoLightChannelKey, value: number): void {
    this.commitRecipe(this.buildLightRecipe(key, value));
  }

  resetLight(): void {
    this.commitRecipe(this.withRecipe({ light: DEFAULT_LIGHT_TONE }));
  }

  setLook(look: PhotoLookPreset): void {
    this.commitRecipe(this.withRecipe({
      look,
      lookStrength: look === 'original' ? 1.0 : resolveLookStrength(this.recipe)
    }));
  }

  previewLookStrength(strength: number): void {
    this.previewRecipeLive(this.withRecipe({ lookStrength: clampUnit(strength) }));
  }

  setLookStrength(strength: number): void {
    this.commitRecipe(this.withRecipe({ lookStrength: clampUnit(strength) }));
  }

  previewFeedFraming(framing: PublishingFeedFraming | undefined): void {
    this.previewRecipeLive({
      rotationQuarterTurns: this.recipe.rotationQuarterTurns,
      straightenDeg: this.recipe.straightenDeg,
      crop: this.recipe.crop,
      aspectPreset: this.recipe.aspectPreset,
      perspective: this.recipe.perspective,
      light: this.recipe.light,
      look: this.recipe.look,
      lookStrength: resolveLookStrength(this.recipe),
      feedFraming: framing,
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
      lookStrength: resolveLookStrength(this.recipe),
      feedFraming: framing,
      coverCrop: this.recipe.coverCrop
    });
  }

  setCoverCrop(crop: MediaCrop | null): void {
    this.commitRecipe(this.withRecipe({
      coverCrop: crop !== null ? sanitizeCropRect(crop) : null
    }));
  }
}
