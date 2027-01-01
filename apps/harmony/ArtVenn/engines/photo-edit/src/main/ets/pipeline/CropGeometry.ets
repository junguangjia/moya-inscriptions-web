import { MediaCrop } from '@artvenn/core-model';
import {
  CROP_ASPECT_OPTIONS,
  CropAspectPreset,
  sanitizeCropRect
} from '../model/PhotoEditRecipe';

export type CropDragHandle = 'none' | 'tl' | 'tr' | 'br' | 'bl' | 't' | 'r' | 'b' | 'l' | 'move';

export interface FittedStageRect {
  readonly x: number;
  readonly y: number;
  readonly width: number;
  readonly height: number;
}

const INTERACTIVE_MIN_CROP: number = 0.08;

/**
 * Computes the largest centered image rect inside a stage container `(stageW, stageH)`
 * with uniform `inset` margin preserving exact `imageAspect = width / height`.
 */
export function computeFittedStageRect(
  stageW: number,
  stageH: number,
  imageAspect: number,
  inset: number = 18
): FittedStageRect {
  const safeW = Number.isFinite(stageW) && stageW > 0 ? stageW : 320;
  const safeH = Number.isFinite(stageH) && stageH > 0 ? stageH : 360;
  const safeAspect = Number.isFinite(imageAspect) && imageAspect > 0 ? Math.max(0.15, Math.min(6.0, imageAspect)) : 1.0;
  const availW = Math.max(40, safeW - inset * 2);
  const availH = Math.max(40, safeH - inset * 2);
  let width = availW;
  let height = width / safeAspect;
  if (height > availH) {
    height = availH;
    width = height * safeAspect;
  }
  return {
    x: (safeW - width) * 0.5,
    y: (safeH - height) * 0.5,
    width,
    height
  };
}

/**
 * Computes the minimum zoom scale needed so a rotated rectangle of aspect `w / h`
 * completely fills its axis-aligned crop bounding box without empty corner wedges.
 */
export function computeStraightenCoverScale(angleDeg: number, imageAspect: number): number {
  if (!Number.isFinite(angleDeg) || Math.abs(angleDeg) < 1e-4) {
    return 1.0;
  }
  const rad = (Math.abs(angleDeg) * Math.PI) / 180.0;
  const c = Math.abs(Math.cos(rad));
  const s = Math.abs(Math.sin(rad));
  const a = Number.isFinite(imageAspect) && imageAspect > 0 ? imageAspect : 1.0;
  const scaleX = c + s / a;
  const scaleY = c + s * a;
  return Math.max(1.0, Math.min(2.6, Math.max(scaleX, scaleY)));
}

/** Resolves the numeric target aspect ratio (`width / height`) for a preset, or 0 for freeform. */
export function resolveAspectPresetRatio(preset: CropAspectPreset): number {
  for (let i = 0; i < CROP_ASPECT_OPTIONS.length; i++) {
    if (CROP_ASPECT_OPTIONS[i].id === preset) {
      return CROP_ASPECT_OPTIONS[i].ratio;
    }
  }
  return 0;
}

/**
 * Hit-tests a local stage point `(px, py)` against the active normalized crop box
 * overlaid on `rect`, prioritizing 4 corners -> 4 edges -> interior pan.
 */
export function hitTestCropHandle(
  px: number,
  py: number,
  rect: FittedStageRect,
  crop: MediaCrop,
  grabRadiusVp: number = 28
): CropDragHandle {
  const left = rect.x + crop.x * rect.width;
  const top = rect.y + crop.y * rect.height;
  const right = left + crop.width * rect.width;
  const bottom = top + crop.height * rect.height;

  const dist = (ax: number, ay: number): number => Math.hypot(px - ax, py - ay);
  const corners: Array<[CropDragHandle, number]> = [
    ['tl', dist(left, top)],
    ['tr', dist(right, top)],
    ['br', dist(right, bottom)],
    ['bl', dist(left, bottom)]
  ];
  let bestCorner: CropDragHandle = 'none';
  let bestDist = grabRadiusVp;
  for (let i = 0; i < corners.length; i++) {
    if (corners[i][1] <= bestDist) {
      bestDist = corners[i][1];
      bestCorner = corners[i][0];
    }
  }
  if (bestCorner !== 'none') {
    return bestCorner;
  }

  const edgeTol = Math.max(16, grabRadiusVp * 0.72);
  if (px >= left - edgeTol && px <= right + edgeTol) {
    if (Math.abs(py - top) <= edgeTol) return 't';
    if (Math.abs(py - bottom) <= edgeTol) return 'b';
  }
  if (py >= top - edgeTol && py <= bottom + edgeTol) {
    if (Math.abs(px - left) <= edgeTol) return 'l';
    if (Math.abs(px - right) <= edgeTol) return 'r';
  }
  if (px >= left && px <= right && py >= top && py <= bottom) {
    return 'move';
  }
  return 'none';
}

/**
 * Computes the next normalized crop rect `[0..1]` from an initial crop rect and
 * normalized drag delta `(dxNorm, dyNorm)`, enforcing interactive minimums, image
 * boundary clamping, and optional locked aspect ratio (`targetRatio > 0`).
 */
export function applyCropHandleDrag(
  startCrop: MediaCrop,
  handle: CropDragHandle,
  dxNorm: number,
  dyNorm: number,
  imageAspect: number,
  aspectPreset: CropAspectPreset
): MediaCrop {
  const safeStart = sanitizeCropRect(startCrop);
  if (handle === 'none') {
    return safeStart;
  }
  const safeAspect = Number.isFinite(imageAspect) && imageAspect > 0 ? imageAspect : 1.0;

  if (handle === 'move') {
    const nextX = Math.max(0, Math.min(1 - safeStart.width, safeStart.x + dxNorm));
    const nextY = Math.max(0, Math.min(1 - safeStart.height, safeStart.y + dyNorm));
    return sanitizeCropRect({ x: nextX, y: nextY, width: safeStart.width, height: safeStart.height });
  }

  let l = safeStart.x;
  let t = safeStart.y;
  let r = safeStart.x + safeStart.width;
  let b = safeStart.y + safeStart.height;

  const targetRatio = resolveAspectPresetRatio(aspectPreset);
  const lockedNormRatio = targetRatio > 0 ? targetRatio / safeAspect : 0; // crop.width / crop.height

  if (lockedNormRatio <= 0) {
    // Freeform drag
    if (handle === 'tl' || handle === 'bl' || handle === 'l') {
      l = Math.max(0, Math.min(r - INTERACTIVE_MIN_CROP, l + dxNorm));
    }
    if (handle === 'tr' || handle === 'br' || handle === 'r') {
      r = Math.min(1, Math.max(l + INTERACTIVE_MIN_CROP, r + dxNorm));
    }
    if (handle === 'tl' || handle === 'tr' || handle === 't') {
      t = Math.max(0, Math.min(b - INTERACTIVE_MIN_CROP, t + dyNorm));
    }
    if (handle === 'bl' || handle === 'br' || handle === 'b') {
      b = Math.min(1, Math.max(t + INTERACTIVE_MIN_CROP, b + dyNorm));
    }
    return sanitizeCropRect({ x: l, y: t, width: r - l, height: b - t });
  }

  // Aspect-locked drag: keep opposite anchor pinned and fit within [0..1]
  const minW = Math.max(INTERACTIVE_MIN_CROP, INTERACTIVE_MIN_CROP * lockedNormRatio);
  const minH = Math.max(INTERACTIVE_MIN_CROP, INTERACTIVE_MIN_CROP / lockedNormRatio);

  if (handle === 'tl') {
    const candW = Math.max(minW, r - Math.max(0, l + dxNorm));
    const candH = Math.max(minH, b - Math.max(0, t + dyNorm));
    let w = Math.abs(dxNorm) >= Math.abs(dyNorm) ? candW : candH * lockedNormRatio;
    let h = w / lockedNormRatio;
    const maxW = Math.min(r, b * lockedNormRatio);
    w = Math.max(minW, Math.min(maxW, w));
    h = w / lockedNormRatio;
    return sanitizeCropRect({ x: r - w, y: b - h, width: w, height: h });
  }
  if (handle === 'tr') {
    const candW = Math.max(minW, Math.min(1, r + dxNorm) - l);
    const candH = Math.max(minH, b - Math.max(0, t + dyNorm));
    let w = Math.abs(dxNorm) >= Math.abs(dyNorm) ? candW : candH * lockedNormRatio;
    const maxW = Math.min(1 - l, b * lockedNormRatio);
    w = Math.max(minW, Math.min(maxW, w));
    const h = w / lockedNormRatio;
    return sanitizeCropRect({ x: l, y: b - h, width: w, height: h });
  }
  if (handle === 'br') {
    const candW = Math.max(minW, Math.min(1, r + dxNorm) - l);
    const candH = Math.max(minH, Math.min(1, b + dyNorm) - t);
    let w = Math.abs(dxNorm) >= Math.abs(dyNorm) ? candW : candH * lockedNormRatio;
    const maxW = Math.min(1 - l, (1 - t) * lockedNormRatio);
    w = Math.max(minW, Math.min(maxW, w));
    const h = w / lockedNormRatio;
    return sanitizeCropRect({ x: l, y: t, width: w, height: h });
  }
  if (handle === 'bl') {
    const candW = Math.max(minW, r - Math.max(0, l + dxNorm));
    const candH = Math.max(minH, Math.min(1, b + dyNorm) - t);
    let w = Math.abs(dxNorm) >= Math.abs(dyNorm) ? candW : candH * lockedNormRatio;
    const maxW = Math.min(r, (1 - t) * lockedNormRatio);
    w = Math.max(minW, Math.min(maxW, w));
    const h = w / lockedNormRatio;
    return sanitizeCropRect({ x: r - w, y: t, width: w, height: h });
  }

  // Edge drag under aspect lock: expand/contract symmetrically along orthogonal axis
  const cx = (l + r) * 0.5;
  const cy = (t + b) * 0.5;
  if (handle === 'l' || handle === 'r') {
    const nextL = handle === 'l' ? Math.max(0, Math.min(r - minW, l + dxNorm)) : l;
    const nextR = handle === 'r' ? Math.min(1, Math.max(l + minW, r + dxNorm)) : r;
    const maxH = Math.min(1, Math.min(cy, 1 - cy) * 2 + 1);
    let w = nextR - nextL;
    let h = w / lockedNormRatio;
    if (h > 1) {
      h = 1;
      w = h * lockedNormRatio;
    }
    const clampedX = handle === 'l' ? r - w : nextL;
    const clampedY = Math.max(0, Math.min(1 - h, cy - h * 0.5));
    if (maxH > 0) {
      return sanitizeCropRect({ x: Math.max(0, Math.min(1 - w, clampedX)), y: clampedY, width: w, height: h });
    }
  }
  const nextT = handle === 't' ? Math.max(0, Math.min(b - minH, t + dyNorm)) : t;
  const nextB = handle === 'b' ? Math.min(1, Math.max(t + minH, b + dyNorm)) : b;
  let h = nextB - nextT;
  let w = h * lockedNormRatio;
  if (w > 1) {
    w = 1;
    h = w / lockedNormRatio;
  }
  const clampedY = handle === 't' ? b - h : nextT;
  const clampedX = Math.max(0, Math.min(1 - w, cx - w * 0.5));
  return sanitizeCropRect({ x: clampedX, y: Math.max(0, Math.min(1 - h, clampedY)), width: w, height: h });
}
