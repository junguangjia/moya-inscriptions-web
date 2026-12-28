import {
  MEDIA_CROP_MINIMUM,
  MEDIA_FEED_CENTRE,
  MediaCrop,
  MediaEdit,
  MediaRotation,
  PublishingFeedFraming,
  canonicalizeMediaEditFeed
} from '@artvenn/core-model';

export type PhotoLookPreset =
  | 'original'
  | 'xuan_paper'
  | 'clear_ink'
  | 'wujin_rubbing'
  | 'chanyi_rubbing'
  | 'vermilion_rubbing';

export interface PhotoLookOption {
  readonly id: PhotoLookPreset;
  readonly label: string;
  readonly subtitle: string;
}

/** Six calligraphic paper & stele rubbing looks aligned with ArtVenn aesthetics. */
export const PHOTO_LOOK_OPTIONS: ReadonlyArray<PhotoLookOption> = [
  { id: 'original', label: '原图', subtitle: '保持原始色调' },
  { id: 'xuan_paper', label: '素宣', subtitle: '温润宣纸底色' },
  { id: 'clear_ink', label: '清墨', subtitle: '通透墨韵层次' },
  { id: 'wujin_rubbing', label: '乌金拓', subtitle: '深沉乌金碑拓' },
  { id: 'chanyi_rubbing', label: '蝉翼拓', subtitle: '清雅蝉翼淡拓' },
  { id: 'vermilion_rubbing', label: '朱拓', subtitle: '朱砂印泥拓本' }
];

export type CropAspectPreset = 'free' | '1:1' | '4:3' | '3:4' | '3:2' | '2:3' | '16:9';

export interface CropAspectOption {
  readonly id: CropAspectPreset;
  readonly label: string;
  readonly ratio: number; // 0 for free
}

export const CROP_ASPECT_OPTIONS: ReadonlyArray<CropAspectOption> = [
  { id: 'free', label: '自由', ratio: 0 },
  { id: '1:1', label: '1:1', ratio: 1.0 },
  { id: '4:3', label: '4:3', ratio: 4.0 / 3.0 },
  { id: '3:4', label: '3:4', ratio: 3.0 / 4.0 },
  { id: '3:2', label: '3:2', ratio: 1.5 },
  { id: '2:3', label: '2:3', ratio: 2.0 / 3.0 },
  { id: '16:9', label: '16:9', ratio: 16.0 / 9.0 }
];

export interface NormalizedPoint {
  readonly x: number;
  readonly y: number;
}

/** 4-corner perspective quad in normalized [0..1] source coordinates plus keystone sliders (-45..45). */
export interface PerspectiveQuad {
  readonly topLeft: NormalizedPoint;
  readonly topRight: NormalizedPoint;
  readonly bottomRight: NormalizedPoint;
  readonly bottomLeft: NormalizedPoint;
  readonly verticalKeystoneDeg: number;
  readonly horizontalKeystoneDeg: number;
}

export const IDENTITY_PERSPECTIVE_QUAD: PerspectiveQuad = {
  topLeft: { x: 0, y: 0 },
  topRight: { x: 1, y: 0 },
  bottomRight: { x: 1, y: 1 },
  bottomLeft: { x: 0, y: 1 },
  verticalKeystoneDeg: 0,
  horizontalKeystoneDeg: 0
};

/** 7 lighting & tonal adjustments in [-1.0 .. 1.0]. */
export interface LightToneAdjustments {
  readonly exposure: number;
  readonly brilliance: number;
  readonly highlights: number;
  readonly shadows: number;
  readonly contrast: number;
  readonly brightness: number;
  readonly blackPoint: number;
}

export const DEFAULT_LIGHT_TONE: LightToneAdjustments = {
  exposure: 0,
  brilliance: 0,
  highlights: 0,
  shadows: 0,
  contrast: 0,
  brightness: 0,
  blackPoint: 0
};

export interface PhotoEditRecipe {
  readonly rotationQuarterTurns: 0 | 1 | 2 | 3;
  readonly straightenDeg: number; // -45 .. 45
  readonly crop: MediaCrop | null;
  readonly aspectPreset: CropAspectPreset;
  readonly perspective: PerspectiveQuad;
  readonly light: LightToneAdjustments;
  readonly look: PhotoLookPreset;
  readonly lookStrength?: number; // 0 .. 1, defaults to 1.0 when omitted
  readonly feedFraming: PublishingFeedFraming | undefined;
  readonly coverCrop: MediaCrop | null;
}

export const DEFAULT_PHOTO_EDIT_RECIPE: PhotoEditRecipe = {
  rotationQuarterTurns: 0,
  straightenDeg: 0,
  crop: null,
  aspectPreset: 'free',
  perspective: IDENTITY_PERSPECTIVE_QUAD,
  light: DEFAULT_LIGHT_TONE,
  look: 'original',
  lookStrength: 1.0,
  feedFraming: undefined,
  coverCrop: null
};

export function resolveLookStrength(recipe: PhotoEditRecipe): number {
  if (recipe.lookStrength === undefined || !Number.isFinite(recipe.lookStrength)) {
    return 1.0;
  }
  return Math.max(0, Math.min(1, recipe.lookStrength));
}

export function clampUnit(v: number): number {
  if (!Number.isFinite(v)) {
    return 0;
  }
  return Math.max(0, Math.min(1, v));
}

export function clampSignedUnit(v: number): number {
  if (!Number.isFinite(v)) {
    return 0;
  }
  return Math.max(-1, Math.min(1, v));
}

export function sanitizeCropRect(crop: MediaCrop): MediaCrop {
  const x = Math.min(1 - MEDIA_CROP_MINIMUM, clampUnit(crop.x));
  const y = Math.min(1 - MEDIA_CROP_MINIMUM, clampUnit(crop.y));
  const rawW = Number.isFinite(crop.width) ? crop.width : 1 - x;
  const rawH = Number.isFinite(crop.height) ? crop.height : 1 - y;
  const maxW = Math.max(MEDIA_CROP_MINIMUM, 1 - x);
  const maxH = Math.max(MEDIA_CROP_MINIMUM, 1 - y);
  const width = Math.max(MEDIA_CROP_MINIMUM, Math.min(maxW, rawW));
  const height = Math.max(MEDIA_CROP_MINIMUM, Math.min(maxH, rawH));
  return { x, y, width, height };
}

export function computeAspectCrop(sourceWidth: number, sourceHeight: number, preset: CropAspectPreset): MediaCrop | null {
  if (
    preset === 'free' ||
    !Number.isFinite(sourceWidth) ||
    !Number.isFinite(sourceHeight) ||
    sourceWidth <= 0 ||
    sourceHeight <= 0
  ) {
    return null;
  }
  let targetRatio = 1.0;
  for (let i = 0; i < CROP_ASPECT_OPTIONS.length; i++) {
    if (CROP_ASPECT_OPTIONS[i].id === preset) {
      targetRatio = CROP_ASPECT_OPTIONS[i].ratio;
      break;
    }
  }
  const srcRatio = sourceWidth / sourceHeight;
  if (Math.abs(srcRatio - targetRatio) < 1e-4) {
    return { x: 0, y: 0, width: 1, height: 1 };
  }
  if (srcRatio > targetRatio) {
    const w = targetRatio / srcRatio;
    return sanitizeCropRect({ x: (1 - w) * 0.5, y: 0, width: w, height: 1 });
  }
  const h = srcRatio / targetRatio;
  return sanitizeCropRect({ x: 0, y: (1 - h) * 0.5, width: 1, height: h });
}

export function isPerspectiveIdentity(quad: PerspectiveQuad): boolean {
  const eps = 1e-4;
  return (
    Math.abs(quad.verticalKeystoneDeg) < eps &&
    Math.abs(quad.horizontalKeystoneDeg) < eps &&
    Math.abs(quad.topLeft.x) < eps &&
    Math.abs(quad.topLeft.y) < eps &&
    Math.abs(quad.topRight.x - 1) < eps &&
    Math.abs(quad.topRight.y) < eps &&
    Math.abs(quad.bottomRight.x - 1) < eps &&
    Math.abs(quad.bottomRight.y - 1) < eps &&
    Math.abs(quad.bottomLeft.x) < eps &&
    Math.abs(quad.bottomLeft.y - 1) < eps
  );
}

export function isLightToneIdentity(light: LightToneAdjustments): boolean {
  const eps = 1e-4;
  return (
    Math.abs(light.exposure) < eps &&
    Math.abs(light.brilliance) < eps &&
    Math.abs(light.highlights) < eps &&
    Math.abs(light.shadows) < eps &&
    Math.abs(light.contrast) < eps &&
    Math.abs(light.brightness) < eps &&
    Math.abs(light.blackPoint) < eps
  );
}

/**
 * True when the recipe carries pixel-level adjustments (perspective keystone,
 * fine straighten, lighting controls, or calligraphic paper/rubbing look) that
 * must be rendered into the client's `standard-image-v1` master bytes.
 */
export function hasPixelLevelEdits(recipe: PhotoEditRecipe): boolean {
  return (
    Math.abs(recipe.straightenDeg) > 1e-4 ||
    !isPerspectiveIdentity(recipe.perspective) ||
    !isLightToneIdentity(recipe.light) ||
    (recipe.look !== 'original' && resolveLookStrength(recipe) > 1e-4)
  );
}

export function quarterTurnsToMediaRotation(turns: 0 | 1 | 2 | 3): MediaRotation {
  if (turns === 1) return 90;
  if (turns === 2) return 180;
  if (turns === 3) return 270;
  return 0;
}

/**
 * Projects a `PhotoEditRecipe` into the strict Backend `MediaEdit` contract
 * (rotation, crop, and canonical `#341` feed framing with defaults omitted).
 * Resolves the author's effective framing BEFORE baking so a cropped + baked
 * image (`crop: null`) preserves its centred `cover` framing honestly instead
 * of reverting to uncropped `contain`.
 */
export function toBackendMediaEdit(recipe: PhotoEditRecipe, bakedPixelsIntoStandard: boolean = false): MediaEdit {
  const effectiveFeed = resolveEffectiveFeedFraming(recipe);
  const rotation: MediaRotation = bakedPixelsIntoStandard ? 0 : quarterTurnsToMediaRotation(recipe.rotationQuarterTurns);
  const crop: MediaCrop | null = bakedPixelsIntoStandard ? null : (recipe.crop !== null ? sanitizeCropRect(recipe.crop) : null);
  const canonicalFeed = canonicalizeMediaEditFeed(crop, effectiveFeed);
  if (canonicalFeed !== undefined) {
    return { rotation, crop, feed: canonicalFeed };
  }
  return { rotation, crop };
}

/**
 * Computes effective feed presentation (`#341`) for tall works and scrolls:
 * - Uncropped tall works default to `contain` (whole scroll visible with mat sides).
 * - Cropped works default to centred `cover` (`y = 0.5`).
 */
export function resolveEffectiveFeedFraming(recipe: PhotoEditRecipe): PublishingFeedFraming {
  if (recipe.feedFraming !== undefined) {
    return recipe.feedFraming;
  }
  if (recipe.crop === null) {
    return { fit: 'contain' };
  }
  return { fit: 'cover', y: MEDIA_FEED_CENTRE };
}
