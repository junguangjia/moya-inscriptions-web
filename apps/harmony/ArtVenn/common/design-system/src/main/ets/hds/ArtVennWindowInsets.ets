/**
 * Reactive hardware-measured window safe-area insets for native HarmonyOS 6 edge-to-edge layout.
 * Updated by `EntryAbility` from `window.setWindowLayoutFullScreen(true)` +
 * `win.getWindowAvoidArea(TYPE_SYSTEM | TYPE_CUTOUT | TYPE_NAVIGATION_INDICATOR)` and
 * `win.on('avoidAreaChange')`. Distinguishes thin gesture-indicator bars (`gestureIndicatorVp`)
 * from solid 3-button virtual navigation bars (`systemNavBarVp`) so floating pills and action bars
 * never overlap virtual buttons and stay cleanly clear of the gesture indicator.
 */
@ObservedV2
export class ArtVennWindowInsetsState {
  @Trace topVp: number = 0;
  @Trace bottomVp: number = 0;
  @Trace leftVp: number = 0;
  @Trace rightVp: number = 0;
  @Trace gestureIndicatorVp: number = 0;
  @Trace systemNavBarVp: number = 0;
  @Trace edgeToEdge: boolean = false;
  @Trace floatingBottomBarActive: boolean = true;

  /** Top padding for single-row top bars sitting right beneath the status bar / cutout. */
  get topBarPadVp(): number {
    return this.topVp + 2;
  }

  /** Total height occupied by a compact single-row top bar (`topVp + 2 + 40 + 4 = topVp + 46`). */
  get topBarContentOffsetVp(): number {
    return this.topVp + 46;
  }

  /** Bottom margin for the floating `HdsTabs` capsule: clears 3-button nav bars cleanly and hugs thin gesture pills safely. */
  get floatingTabBottomMarginVp(): number {
    if (!this.edgeToEdge) {
      return 8;
    }
    if (this.systemNavBarVp > 0) {
      return Math.round(this.systemNavBarVp + 6);
    }
    if (this.gestureIndicatorVp > 0) {
      return Math.max(14, Math.round(this.gestureIndicatorVp - 12));
    }
    return 10;
  }

  /** Bottom padding for `WorkPage` `HdsActionBar`: clears 3-button nav bars and stays above thin gesture pills. */
  get actionBarBottomPadVp(): number {
    if (!this.edgeToEdge) {
      return 8;
    }
    if (this.systemNavBarVp > 0) {
      return Math.round(this.systemNavBarVp + 2);
    }
    if (this.gestureIndicatorVp > 0) {
      return Math.max(10, Math.round(this.gestureIndicatorVp - 10));
    }
    return 10;
  }

  /**
   * Scroll-end clearance: clears the floating bottom `HdsTabs` capsule on compact screens,
   * and shrinks cleanly to system safe-area + 14vp when a left vertical rail is active on unfolded foldables.
   */
  get floatingTabClearanceVp(): number {
    if (!this.floatingBottomBarActive) {
      return Math.max(20, this.bottomVp + 14);
    }
    return Math.max(66, this.floatingTabBottomMarginVp + 56);
  }

  /** Bottom padding for standalone full-screen bars (ArticleEditor, PhotoEdit, Composer, Sheets) clearing any bottom system bar. */
  get standaloneBottomPadVp(): number {
    return Math.max(8, this.bottomVp);
  }

  /** Side margin for centered floating `HdsTabs` capsule, clearing horizontal cutouts symmetrically on compact widths. */
  resolveFloatingCapsuleSideMarginVp(baseSideMarginVp: number = 14): number {
    const base = Number.isFinite(baseSideMarginVp) && baseSideMarginVp > 0 ? baseSideMarginVp : 14;
    return Math.round((base + Math.max(this.leftVp, this.rightVp)) * 10) / 10;
  }

  /** Centered floating `HdsTabs` capsule width (`containerWidth - 2 * sideMargin`) so `barWidth` never fights `barSideMargin`. */
  resolveFloatingCapsuleWidthVp(containerWidthVp: number, baseSideMarginVp: number = 14): number {
    const safeWidth = Number.isFinite(containerWidthVp) && containerWidthVp > 0 ? containerWidthVp : 0;
    const margin = this.resolveFloatingCapsuleSideMarginVp(baseSideMarginVp);
    if (safeWidth <= 0) {
      return 180;
    }
    const available = Math.round((safeWidth - margin * 2) * 10) / 10;
    if (available <= 0) {
      return 180;
    }
    return Math.min(available, Math.max(180, available));
  }

  /** Top inset for the first vertical rail tab item on `md`/`lg`/`xl` so it clears the status bar and top cutout. */
  verticalRailTopInsetVp(): number {
    return Math.max(14, Math.round(this.topVp + 8));
  }

  /** Bottom inset for the last vertical rail tab item on `md`/`lg`/`xl` so it clears gesture and 3-button nav bars. */
  verticalRailBottomInsetVp(): number {
    return Math.max(12, Math.round(this.bottomVp + 8));
  }

  setFloatingBottomBarActive(active: boolean): void {
    this.floatingBottomBarActive = active;
  }

  update(
    topVp: number,
    gestureIndicatorVp: number,
    systemNavBarVp: number,
    edgeToEdge: boolean,
    leftVp: number = 0,
    rightVp: number = 0
  ): void {
    const cleanTop = Number.isFinite(topVp) && topVp > 0 ? Math.round(topVp * 10) / 10 : 0;
    const cleanGesture = Number.isFinite(gestureIndicatorVp) && gestureIndicatorVp > 0 ? Math.round(gestureIndicatorVp * 10) / 10 : 0;
    const cleanSysNav = Number.isFinite(systemNavBarVp) && systemNavBarVp > 0 ? Math.round(systemNavBarVp * 10) / 10 : 0;
    const cleanLeft = Number.isFinite(leftVp) && leftVp > 0 ? Math.round(leftVp * 10) / 10 : 0;
    const cleanRight = Number.isFinite(rightVp) && rightVp > 0 ? Math.round(rightVp * 10) / 10 : 0;
    this.topVp = cleanTop;
    this.gestureIndicatorVp = cleanGesture;
    this.systemNavBarVp = cleanSysNav;
    this.bottomVp = Math.max(cleanGesture, cleanSysNav);
    this.leftVp = cleanLeft;
    this.rightVp = cleanRight;
    this.edgeToEdge = edgeToEdge;
  }

  reset(): void {
    this.topVp = 0;
    this.bottomVp = 0;
    this.leftVp = 0;
    this.rightVp = 0;
    this.gestureIndicatorVp = 0;
    this.systemNavBarVp = 0;
    this.edgeToEdge = false;
    this.floatingBottomBarActive = true;
  }
}

export const ART_VENN_WINDOW_INSETS: ArtVennWindowInsetsState = new ArtVennWindowInsetsState();
