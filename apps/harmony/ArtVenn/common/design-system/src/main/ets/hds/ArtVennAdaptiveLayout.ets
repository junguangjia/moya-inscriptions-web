/**
 * Shared reactive HarmonyOS 6 foldable & multi-device adaptive layout engine.
 * Driven strictly by live window geometry (`vp`), HarmonyOS dual-axis breakpoints
 * (`WidthBreakpoint` × `HeightBreakpoint`), physical fold posture (`display.FoldStatus`
 * including API 15+ tri-fold codes), fold display mode (`display.FoldDisplayMode`),
 * and real crease avoidance rectangles (`display.getCurrentFoldCreaseRegion()`).
 * Never branches on device marketing names or hard-coded physical pixels.
 */

export type AdaptiveWidthBreakpoint = 'xs' | 'sm' | 'md' | 'lg' | 'xl';
export type AdaptiveHeightBreakpoint = 'sm' | 'md' | 'lg';
export type AdaptiveFoldPosture =
  | 'non-foldable'
  | 'folded'
  | 'expanded'
  | 'half-folded'
  | 'tri-expanded'
  | 'unknown';
export type AdaptiveFoldDisplayMode =
  | 'unknown'
  | 'full'
  | 'main'
  | 'sub'
  | 'coordination';
export type AdaptiveCreaseOrientation = 'none' | 'horizontal' | 'vertical';
export type AdaptiveNavigationChrome =
  | 'bottom-floating'
  | 'left-rail-compact'
  | 'left-rail-wide';

export interface CreaseRectVp {
  readonly left: number;
  readonly top: number;
  readonly width: number;
  readonly height: number;
}

export interface ResolvedCreaseGeometry {
  readonly orientation: AdaptiveCreaseOrientation;
  readonly leftVp: number;
  readonly topVp: number;
  readonly widthVp: number;
  readonly heightVp: number;
}

const COMPACT_WIDTH_MAX_EXCLUSIVE_VP: number = 600;
const WIDE_WIDTH_MIN_INCLUSIVE_VP: number = 840;
const XL_WIDTH_MIN_INCLUSIVE_VP: number = 1440;
const XS_WIDTH_MAX_EXCLUSIVE_VP: number = 320;

export function sanitizeVp(value: number): number {
  if (!Number.isFinite(value) || value < 0) {
    return 0;
  }
  return Math.round(value * 10) / 10;
}

export function classifyWidthBreakpointVp(widthVp: number): AdaptiveWidthBreakpoint {
  const safeW = sanitizeVp(widthVp);
  if (safeW >= XL_WIDTH_MIN_INCLUSIVE_VP) {
    return 'xl';
  }
  if (safeW >= WIDE_WIDTH_MIN_INCLUSIVE_VP) {
    return 'lg';
  }
  if (safeW >= COMPACT_WIDTH_MAX_EXCLUSIVE_VP) {
    return 'md';
  }
  if (safeW >= XS_WIDTH_MAX_EXCLUSIVE_VP) {
    return 'sm';
  }
  return 'xs';
}

export function classifyHeightBreakpointRatio(widthVp: number, heightVp: number): AdaptiveHeightBreakpoint {
  const safeW = sanitizeVp(widthVp);
  const safeH = sanitizeVp(heightVp);
  if (safeW <= 0 || safeH <= 0) {
    return 'lg';
  }
  const ratio = safeH / safeW;
  if (ratio < 0.8) {
    return 'sm';
  }
  if (ratio < 1.2) {
    return 'md';
  }
  return 'lg';
}

export function mapSystemHeightBreakpointEnum(
  rawEnumValue: number,
  fallbackWidthVp: number,
  fallbackHeightVp: number
): AdaptiveHeightBreakpoint {
  if (rawEnumValue === 0) {
    return 'sm';
  }
  if (rawEnumValue === 1) {
    return 'md';
  }
  if (rawEnumValue === 2) {
    return 'lg';
  }
  return classifyHeightBreakpointRatio(fallbackWidthVp, fallbackHeightVp);
}

/**
 * Maps HarmonyOS `display.FoldStatus` enum values — including API 15+ tri-fold
 * dual-axis codes (11..13, 21..23) — into semantic layout postures.
 */
export function classifyFoldStatusCode(rawCode: number): AdaptiveFoldPosture {
  switch (rawCode) {
    case 1: // FOLD_STATUS_EXPANDED
    case 12: // FOLD_STATUS_FOLDED_WITH_SECOND_EXPANDED
      return 'expanded';
    case 11: // FOLD_STATUS_EXPANDED_WITH_SECOND_EXPANDED (tri-fold fully open)
      return 'tri-expanded';
    case 2: // FOLD_STATUS_FOLDED
      return 'folded';
    case 3: // FOLD_STATUS_HALF_FOLDED
    case 13: // FOLD_STATUS_HALF_FOLDED_WITH_SECOND_EXPANDED
    case 21: // FOLD_STATUS_EXPANDED_WITH_SECOND_HALF_FOLDED
    case 22: // FOLD_STATUS_FOLDED_WITH_SECOND_HALF_FOLDED
    case 23: // FOLD_STATUS_HALF_FOLDED_WITH_SECOND_HALF_FOLDED
      return 'half-folded';
    default:
      return 'unknown';
  }
}

export function classifyFoldDisplayModeCode(rawCode: number): AdaptiveFoldDisplayMode {
  switch (rawCode) {
    case 1:
      return 'full';
    case 2:
      return 'main';
    case 3:
      return 'sub';
    case 4:
      return 'coordination';
    default:
      return 'unknown';
  }
}

/**
 * Classifies physical crease rects intersecting the active window into
 * horizontal (hover tabletop crease) or vertical (book-fold center spine) avoidance bounds.
 */
export function resolveCreaseGeometry(
  rects: ReadonlyArray<CreaseRectVp>,
  windowWidthVp: number,
  windowHeightVp: number
): ResolvedCreaseGeometry {
  const safeW = sanitizeVp(windowWidthVp);
  const safeH = sanitizeVp(windowHeightVp);
  if (safeW < 180 || safeH < 180 || rects.length === 0) {
    return { orientation: 'none', leftVp: 0, topVp: 0, widthVp: 0, heightVp: 0 };
  }

  for (let i = 0; i < rects.length; i++) {
    const r = rects[i];
    const w = sanitizeVp(r.width);
    const h = sanitizeVp(r.height);
    if (w <= 0 || h <= 0) {
      continue;
    }
    const rawLeft = Number.isFinite(r.left) ? r.left : 0;
    const rawTop = Number.isFinite(r.top) ? r.top : 0;
    const left = Math.max(0, rawLeft);
    const top = Math.max(0, rawTop);
    const right = Math.min(safeW, rawLeft + w);
    const bottom = Math.min(safeH, rawTop + h);
    const clipW = right - left;
    const clipH = bottom - top;
    if (clipW <= 0 || clipH <= 0) {
      continue;
    }

    // Horizontal hinge across middle band -> hover / tabletop split
    if (clipW >= clipH * 1.25 && top > 64 && bottom < safeH - 64) {
      return {
        orientation: 'horizontal',
        leftVp: left,
        topVp: top,
        widthVp: clipW,
        heightVp: clipH
      };
    }

    // Vertical hinge across middle band -> book-fold two-leaf spine
    if (clipH >= clipW * 1.25 && left > 64 && right < safeW - 64) {
      return {
        orientation: 'vertical',
        leftVp: left,
        topVp: top,
        widthVp: clipW,
        heightVp: clipH
      };
    }
  }

  return { orientation: 'none', leftVp: 0, topVp: 0, widthVp: 0, heightVp: 0 };
}

@ObservedV2
export class ArtVennAdaptiveState {
  @Trace windowWidthVp: number = 390;
  @Trace windowHeightVp: number = 844;
  @Trace widthBreakpoint: AdaptiveWidthBreakpoint = 'sm';
  @Trace heightBreakpoint: AdaptiveHeightBreakpoint = 'lg';
  @Trace isFoldable: boolean = false;
  @Trace foldPosture: AdaptiveFoldPosture = 'non-foldable';
  @Trace foldDisplayMode: AdaptiveFoldDisplayMode = 'unknown';
  @Trace creaseOrientation: AdaptiveCreaseOrientation = 'none';
  @Trace creaseLeftVp: number = 0;
  @Trace creaseTopVp: number = 0;
  @Trace creaseWidthVp: number = 0;
  @Trace creaseHeightVp: number = 0;

  get navigationChrome(): AdaptiveNavigationChrome {
    const bp = this.widthBreakpoint;
    if (bp === 'lg' || bp === 'xl') {
      return 'left-rail-wide';
    }
    if (bp === 'md') {
      return 'left-rail-compact';
    }
    return 'bottom-floating';
  }

  get useVerticalTabRail(): boolean {
    return this.navigationChrome !== 'bottom-floating';
  }

  get railWidthVp(): number {
    const mode = this.navigationChrome;
    if (mode === 'left-rail-wide') {
      return 84;
    }
    if (mode === 'left-rail-compact') {
      return 68;
    }
    return 0;
  }

  get contentWidthVp(): number {
    return Math.max(280, Math.round((this.windowWidthVp - this.railWidthVp) * 10) / 10);
  }

  /** Content pane width adjusted for rail width and horizontal cutout/system avoid insets (`leftVp` / `rightVp`). */
  resolveShellContentWidthVp(leftCutoutVp: number = 0, rightCutoutVp: number = 0): number {
    const safeLeft = sanitizeVp(leftCutoutVp);
    const safeRight = sanitizeVp(rightCutoutVp);
    return Math.max(
      280,
      Math.round((this.windowWidthVp - this.railWidthVp - safeLeft - safeRight) * 10) / 10
    );
  }

  get isCompactWidth(): boolean {
    return this.widthBreakpoint === 'xs' || this.widthBreakpoint === 'sm';
  }

  get isMediumWidth(): boolean {
    return this.widthBreakpoint === 'md';
  }

  get isWideWidth(): boolean {
    return this.widthBreakpoint === 'lg' || this.widthBreakpoint === 'xl';
  }

  /** Square unfolded bi-fold screen (e.g. Huawei Mate X5 / Mate X6 inner display). */
  get isSquareUnfolded(): boolean {
    return this.widthBreakpoint === 'md' && this.heightBreakpoint === 'md';
  }

  /** Wide & short viewport (e.g. Pura X wide-fold or landscape split-screen). */
  get isWideShort(): boolean {
    return (this.widthBreakpoint === 'md' || this.widthBreakpoint === 'lg') &&
      this.heightBreakpoint === 'sm';
  }

  /** True when the foldable is half-folded in tabletop hover orientation (horizontal crease). */
  get isHoverMode(): boolean {
    if (this.foldPosture !== 'half-folded') {
      return false;
    }
    if (this.creaseOrientation === 'horizontal') {
      return true;
    }
    if (this.creaseOrientation === 'vertical') {
      return false;
    }
    // Fallback when crease rects are omitted by a simulator while posture is half-folded:
    // only activate tabletop hover in landscape orientation (`windowWidthVp > windowHeightVp`).
    return this.creaseOrientation === 'none' &&
      this.windowWidthVp > this.windowHeightVp &&
      this.windowHeightVp >= 480;
  }

  /** True for tabbed root screens that can show master-detail / two-leaf spreads cleanly. */
  get supportsTwoLeafLayout(): boolean {
    return !this.isHoverMode && this.contentWidthVp >= 560;
  }

  /** True for full-screen pushed destinations (WorkPage, ArticleReader, Composer, PhotoEdit). */
  get supportsFullScreenTwoLeaf(): boolean {
    return !this.isHoverMode && this.windowWidthVp >= 600;
  }

  /** Responsive outer horizontal margin (`16vp` phone -> `20vp` unfolded -> `24vp` wide/tri-fold). */
  get sideMarginVp(): number {
    if (this.isWideWidth) {
      return 24;
    }
    if (this.isMediumWidth) {
      return 20;
    }
    return 16;
  }

  /**
   * Native HarmonyOS modal sheet presentation:
   * bottom half-sheet on compact outer screens, centered floating card dialog on unfolded md/lg/xl.
   */
  get sheetPreferType(): SheetType {
    return this.isCompactWidth ? SheetType.BOTTOM : SheetType.CENTER;
  }

  /** Vertical crease avoidance gap for full-screen two-leaf book spreads (`WorkPage`, `ArticleReader`). */
  get verticalSpineGapVp(): number {
    if (this.creaseOrientation === 'vertical' && this.creaseWidthVp > 0) {
      return Math.min(32, Math.max(12, Math.round(this.creaseWidthVp)));
    }
    return 1;
  }

  /** Preferred left-leaf width fraction respecting a vertical fold hinge when present. */
  get fullScreenLeftLeafRatio(): number {
    if (this.creaseOrientation === 'vertical' && this.windowWidthVp > 0) {
      const centerRatio = (this.creaseLeftVp + this.creaseWidthVp * 0.5) / this.windowWidthVp;
      if (centerRatio >= 0.42 && centerRatio <= 0.58) {
        return Math.round(centerRatio * 100) / 100;
      }
    }
    return 0.52;
  }

  /** Upper viewing height (vp) in tabletop hover mode, staying cleanly above the physical crease. */
  get hoverUpperHeightVp(): number {
    if (this.creaseOrientation === 'horizontal' && this.creaseTopVp > 80) {
      return Math.round(this.creaseTopVp);
    }
    return Math.round(this.windowHeightVp * 0.48);
  }

  /** Horizontal crease height (vp) to keep completely clear of interactive controls in hover mode. */
  get hoverCreaseHeightVp(): number {
    if (this.creaseOrientation === 'horizontal' && this.creaseHeightVp > 0) {
      return Math.min(48, Math.max(12, Math.round(this.creaseHeightVp)));
    }
    return 20;
  }

  /** Computes responsive masonry/grid column count from actual container width (`vp`). */
  resolveGridColumns(paneWidthVp: number, compactCols: number, mediumCols: number, wideCols: number): number {
    const w = sanitizeVp(paneWidthVp);
    if (w >= 820) {
      return wideCols;
    }
    if (w >= 540) {
      return mediumCols;
    }
    return compactCols;
  }

  updateGeometry(
    widthVp: number,
    heightVp: number,
    systemWidthBp?: AdaptiveWidthBreakpoint,
    systemHeightBp?: AdaptiveHeightBreakpoint
  ): void {
    const nextW = sanitizeVp(widthVp);
    const nextH = sanitizeVp(heightVp);
    if (nextW > 0) {
      this.windowWidthVp = nextW;
    }
    if (nextH > 0) {
      this.windowHeightVp = nextH;
    }
    this.widthBreakpoint = systemWidthBp !== undefined
      ? systemWidthBp
      : classifyWidthBreakpointVp(this.windowWidthVp);
    this.heightBreakpoint = systemHeightBp !== undefined
      ? systemHeightBp
      : classifyHeightBreakpointRatio(this.windowWidthVp, this.windowHeightVp);
  }

  updateFoldState(
    isFoldable: boolean,
    posture: AdaptiveFoldPosture,
    displayMode: AdaptiveFoldDisplayMode = this.foldDisplayMode
  ): void {
    this.isFoldable = isFoldable;
    this.foldPosture = posture;
    this.foldDisplayMode = displayMode;
  }

  updateCreaseRects(rects: ReadonlyArray<CreaseRectVp>): void {
    const resolved = resolveCreaseGeometry(rects, this.windowWidthVp, this.windowHeightVp);
    this.creaseOrientation = resolved.orientation;
    this.creaseLeftVp = resolved.leftVp;
    this.creaseTopVp = resolved.topVp;
    this.creaseWidthVp = resolved.widthVp;
    this.creaseHeightVp = resolved.heightVp;
  }

  reset(): void {
    this.windowWidthVp = 390;
    this.windowHeightVp = 844;
    this.widthBreakpoint = 'sm';
    this.heightBreakpoint = 'lg';
    this.isFoldable = false;
    this.foldPosture = 'non-foldable';
    this.foldDisplayMode = 'unknown';
    this.creaseOrientation = 'none';
    this.creaseLeftVp = 0;
    this.creaseTopVp = 0;
    this.creaseWidthVp = 0;
    this.creaseHeightVp = 0;
  }
}

export const ART_VENN_ADAPTIVE: ArtVennAdaptiveState = new ArtVennAdaptiveState();
