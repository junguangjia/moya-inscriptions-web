/**
 * Accessibility, motion reduction, and touch-target invariants (`behavior-accessibility-pass`):
 * - Enforces >= 44 vp interactive touch targets.
 * - Collapses ornamental transition durations to 0 ms when `reduceMotion` is active.
 * - Safely bounds dynamic system `fontSizeScale` within `[1.0, 1.75]` for stable layouts.
 */

export const MIN_TOUCH_TARGET_VP: number = 44;
export const MAX_READABLE_FONT_SCALE: number = 1.75;

export interface AccessibilityPolicy {
  readonly reduceMotion: boolean;
  readonly highContrast: boolean;
  readonly screenReaderEnabled: boolean;
  readonly fontSizeScale: number;
}

export const DEFAULT_ACCESSIBILITY_POLICY: AccessibilityPolicy = {
  reduceMotion: false,
  highContrast: false,
  screenReaderEnabled: false,
  fontSizeScale: 1.0
};

export function resolveMotionDurationMs(baseDurationMs: number, reduceMotion: boolean): number {
  if (reduceMotion || !Number.isFinite(baseDurationMs) || baseDurationMs <= 0) {
    return 0;
  }
  return Math.round(baseDurationMs);
}

export function clampReadableFontScale(rawScale: number | undefined): number {
  if (rawScale === undefined || !Number.isFinite(rawScale) || rawScale <= 0) {
    return 1.0;
  }
  if (rawScale < 1.0) {
    return 1.0;
  }
  if (rawScale > MAX_READABLE_FONT_SCALE) {
    return MAX_READABLE_FONT_SCALE;
  }
  return Math.round(rawScale * 100) / 100;
}

export function isAdequateTouchTarget(widthVp: number, heightVp: number): boolean {
  return widthVp >= MIN_TOUCH_TARGET_VP && heightVp >= MIN_TOUCH_TARGET_VP;
}
