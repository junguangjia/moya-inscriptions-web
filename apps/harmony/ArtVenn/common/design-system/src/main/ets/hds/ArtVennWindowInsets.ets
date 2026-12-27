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
  @Trace gestureIndicatorVp: number = 0;
  @Trace systemNavBarVp: number = 0;
  @Trace edgeToEdge: boolean = false;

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

  /** Scroll-end clearance so list content scrolls cleanly past the compact floating `HdsTabs` capsule. */
  get floatingTabClearanceVp(): number {
    return Math.max(66, this.floatingTabBottomMarginVp + 56);
  }

  /** Bottom padding for standalone full-screen bars (ArticleEditor, PhotoEdit, Composer, Sheets) clearing any bottom system bar. */
  get standaloneBottomPadVp(): number {
    return Math.max(8, this.bottomVp);
  }

  update(topVp: number, gestureIndicatorVp: number, systemNavBarVp: number, edgeToEdge: boolean): void {
    const cleanTop = Number.isFinite(topVp) && topVp > 0 ? Math.round(topVp * 10) / 10 : 0;
    const cleanGesture = Number.isFinite(gestureIndicatorVp) && gestureIndicatorVp > 0 ? Math.round(gestureIndicatorVp * 10) / 10 : 0;
    const cleanSysNav = Number.isFinite(systemNavBarVp) && systemNavBarVp > 0 ? Math.round(systemNavBarVp * 10) / 10 : 0;
    this.topVp = cleanTop;
    this.gestureIndicatorVp = cleanGesture;
    this.systemNavBarVp = cleanSysNav;
    this.bottomVp = Math.max(cleanGesture, cleanSysNav);
    this.edgeToEdge = edgeToEdge;
  }

  reset(): void {
    this.topVp = 0;
    this.bottomVp = 0;
    this.gestureIndicatorVp = 0;
    this.systemNavBarVp = 0;
    this.edgeToEdge = false;
  }
}

export const ART_VENN_WINDOW_INSETS: ArtVennWindowInsetsState = new ArtVennWindowInsetsState();
